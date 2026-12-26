package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;
import java.util.function.Predicate;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;
import io.opencelium.execution.secrets.RunKey;

/**
 * The first building block of the engine: it accepts the job message of a run from the transport and starts the run, in the
 * same way in each application. It also knows its open runs, so that a stop from the transport finds its run. The host
 * application makes the object, because it implements the contracts of the keys and of the reports.
 */
public final class RunIntake {

	private static final Log LOG = LogFactory.getLog(RunIntake.class);

	/**
	 * The longest wait for the open requests at the end of the process. Most external systems give their response in this
	 * time, and an operator does not wait too long for the end of the application.
	 */
	private static final Duration LONGEST_WAIT_AT_THE_END_OF_THE_PROCESS = Duration.ofSeconds(30);

	private final JobMessageOpen jobMessages;

	private final RunReports reports;

	private final Clock clock;

	private final RunPreparation preparation;

	private final RunExecution execution;

	private final ThreadFactory threads;

	/**
	 * Each run from the accept of its job message to the end of its thread, by run ID. The removal compares the open run too,
	 * so it never removes the one of another job message with the same run ID.
	 */
	private final Map<String, OpenRun> openRuns = new ConcurrentHashMap<>();

	/**
	 * @param jobMessages opens the bytes with the keys of the engine
	 * @param reports     gets each refused job message, and each change of a run
	 * @param clock       the clock for the latest start time, for the longest run time, and for the wait at the end of the
	 *                    process
	 * @param preparation finds the mistakes of a workflow before the first request of its run
	 * @param execution   executes the workflow of a run without a mistake
	 * @param threads     makes the thread of each run, and the thread of each branch of a Parallel
	 */
	public RunIntake(JobMessageOpen jobMessages, RunReports reports, Clock clock, RunPreparation preparation,
			RunExecution execution, ThreadFactory threads) {
		this.jobMessages = jobMessages;
		this.reports = reports;
		this.clock = clock;
		this.preparation = preparation;
		this.execution = execution;
		this.threads = threads;
	}

	/**
	 * Accepts the job message of a run that can start now, and gives the run its own thread. The call does not wait for this
	 * thread. A job message that the engine cannot open gives only the report of the refusal, when its bytes still name a
	 * run. A job message that comes at the latest start time or later gives no report, because core knows this time itself.
	 * <p>
	 * The thread examines the full workflow before the first request of the run. With 1 mistake or more, the run is failed:
	 * the intake reports its end with all errors and with the alias of each node, and the run sends nothing. A run without a
	 * mistake executes on the same thread until its end, and each branch of a Parallel gets a thread of its own.
	 * <p>
	 * The examination of a large workflow needs time. So the thread compares the latest start time again directly before the
	 * start of the flow. A run that comes to its flow at this time or later sends nothing and gets no report. The same
	 * applies to a run whose scripts still wait for the script engine at this time: its thread ends then.
	 * <p>
	 * An exception or a fault of the JVM is an internal error, also in the examination. The run is then failed with
	 * {@code internal-error}. The end of the thread closes the key of the run in each case, and {@link #stopOpenRuns} can
	 * close it earlier.
	 * <p>
	 * After the return of this call, {@link #stop} finds the run until its end.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 */
	public void start(byte[] jobMessage) {
		// Before the key of the run is open, so that no missing memory for this object leaves the key open.
		OpenRun open = new OpenRun(reports);
		accept(jobMessage).ifPresent(accepted -> startThread(accepted, open));
	}

	/**
	 * Stops 1 run, because an OpenCelium user wants it. The call does not wait for the end of the run, which comes as a
	 * report. A run whose flow did not start yet sends nothing, and the report of its end is its only one. When the
	 * examination of its workflow finds mistakes, this report has them too. Each other run starts no new node and sends no new
	 * request, but an open request comes to its end. A second stop changes nothing. A stop of a run that the engine does not
	 * have, or not any more, has no effect.
	 *
	 * @param run the run ID
	 */
	public void stop(String run) {
		OpenRun open = openRuns.get(run);
		if (open != null) {
			open.stopSign().stopByUser();
		}
	}

	/**
	 * Stops open runs for a reason of their process. No new node of these runs starts, and no new request goes out, but an
	 * open request comes to its end. A run that waits for its start sends nothing and gets no report, because core knows its
	 * latest start time itself.
	 * <ul>
	 * <li>{@link ProcessStopReason#PROCESS_ENDED}: the call waits until no request of the runs is open, 30 seconds or less.
	 * The end of each run is reported before the return of the call. A run whose request is still open after 30 seconds ends
	 * then. Its key is closed, and its request gives no report later.</li>
	 * <li>{@link ProcessStopReason#DATABASE_LOST}: the call returns at once. Each run ends with its last request, also when
	 * this takes longer than 30 seconds.</li>
	 * </ul>
	 *
	 * @param runs   selects the runs by their run ID; each other run continues
	 * @param reason why the application stops the runs
	 */
	public void stopOpenRuns(Predicate<String> runs, ProcessStopReason reason) {
		Instant limit = clock.instant().plus(LONGEST_WAIT_AT_THE_END_OF_THE_PROCESS);
		Map<String, OpenRun> withoutAnEnd = stopEach(runs, reason);
		if (reason == ProcessStopReason.PROCESS_ENDED) {
			// Again after the wait, because the intake can accept a run during it.
			while (!withoutAnEnd.isEmpty()) {
				withoutAnEnd.forEach((run, open) -> open.awaitTheEnd(run, clock, limit));
				withoutAnEnd = stopEach(runs, reason);
			}
		}
	}

	/** @return each selected run whose end the application gets later */
	private Map<String, OpenRun> stopEach(Predicate<String> runs, ProcessStopReason reason) {
		Map<String, OpenRun> withoutAnEnd = new HashMap<>();
		openRuns.forEach((run, open) -> {
			if (runs.test(run) && open.stopByProcess(reason)) {
				withoutAnEnd.put(run, open);
			}
		});
		return withoutAnEnd;
	}

	/**
	 * Closes the key and forgets the run also when the thread does not start, for example without memory: only the thread
	 * does it later.
	 */
	private void startThread(OpenedJobMessage accepted, OpenRun open) {
		String run = accepted.message().run();
		try {
			open.setKey(accepted.key());
			openRuns.put(run, open);
			threads.newThread(() -> run(accepted, open)).start();
		}
		catch (RuntimeException | Error failure) {
			accepted.key().close();
			forget(run, open);
			throw failure;
		}
	}

	/** Closes the run too, so that no wait for its end goes on without its thread. */
	private void forget(String run, OpenRun open) {
		open.close();
		openRuns.remove(run, open);
	}

	/**
	 * The work of the thread of 1 run. Each step gives its own internal error to the report of the end, so only a failure of
	 * this report itself comes to the end of the method. The run then has no other report, and the application log has the
	 * cause.
	 */
	private void run(OpenedJobMessage accepted, OpenRun open) {
		JobMessage message = accepted.message();
		try (RunKey _ = accepted.key()) {
			// 1 object for the 2 steps, because the execution runs the scripts that the preparation compiled. Its
			// creation reads only the limits and the time zone of the run, and an unknown time zone gives a mistake
			// only in the examination. So the creation has no failure that needs a report.
			Optional<ScriptRunner> scripts = preparation.scriptsOf(message);
			// Without a result, the latest start time is over. Core knows this time itself, so the run gets no report.
			errorsOf(message, scripts).ifPresent(errors -> executeOrFail(accepted, scripts, open, errors));
		}
		catch (RuntimeException | Error failure) {
			InternalErrors.ofRun(message.run(), failure);
		}
		finally {
			forget(message.run(), open);
		}
	}

	/**
	 * @param scripts the prepared scripts of the run; empty without a script engine
	 * @param errors  the errors that the engine found before the flow; empty for a run that can execute
	 */
	private void executeOrFail(OpenedJobMessage accepted, Optional<ScriptRunner> scripts, OpenRun open,
			List<ReportedError> errors) {
		if (errors.isEmpty()) {
			execution.execute(accepted, scripts, open.stopSign(), clock, open, threads);
			return;
		}
		JobMessage message = accepted.message();
		FlowEnd end = open.stopSign().endBeforeTheFlow(errors);
		open.runEnded(
				new RunEndReport(message.run(), end.state(), end.errors(), List.copyOf(message.nodes().keySet())));
	}

	/**
	 * @return the mistakes of the workflow, or the internal error of their examination; an empty list for a correct
	 *         workflow, and nothing when the latest start time came before the end of the examination
	 */
	private Optional<List<ReportedError>> errorsOf(JobMessage message, Optional<ScriptRunner> scripts) {
		try {
			return preparation.errorsOf(message, scripts, clock);
		}
		catch (RuntimeException | Error defect) {
			return Optional.of(List.of(InternalErrors.ofRun(message.run(), defect)));
		}
	}

	/**
	 * Opens the job message and examines the latest start time for the first time. It reports a job message that it cannot
	 * open, when the bytes still name a run. It does not report a job message that comes too late, because core knows the
	 * latest start time itself. It closes the key of such a run.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 * @return the opened job message of a run that is before its latest start time, whose key the caller closes at the end
	 *         of the run; nothing when the run must not start
	 */
	Optional<OpenedJobMessage> accept(byte[] jobMessage) {
		Optional<OpenedJobMessage> opened = jobMessages.open(jobMessage);
		if (opened.isEmpty()) {
			refuse(jobMessage);
			return Optional.empty();
		}
		if (clock.instant().isBefore(opened.get().message().startBefore())) {
			return opened;
		}
		opened.get().key().close();
		return Optional.empty();
	}

	/**
	 * The log line has the format number too: an unknown one shows an operator that this version of the engine is older than
	 * core, and a known one shows a changed job message or another key. A run ID has only lower-case letters and digits, so
	 * the log line shows no other part of the bytes.
	 */
	private void refuse(byte[] jobMessage) {
		Optional<JobMessageStart> start = JobMessageStart.readFrom(jobMessage);
		if (start.isEmpty()) {
			LOG.warn("The engine refused a job message that names no run.");
			return;
		}
		LOG.warn("The engine refused the job message of the run " + start.get().run() + " with the format number "
				+ start.get().format() + ".");
		reports.jobMessageRefused(start.get().run());
	}

}
