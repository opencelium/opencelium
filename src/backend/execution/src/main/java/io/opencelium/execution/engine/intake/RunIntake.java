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
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.engine.ProcessStopReason;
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
	 * The longest wait for the open requests and scripts at the end of the process. Most external systems give their response
	 * in this time, and an operator does not wait too long for the end of the application.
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
	 * run. Each other job message gives 1 report of the end of its run, whatever ends the run, because core keeps the run
	 * open until this report. The only exception is a failure of this call: the engine then does not have the run.
	 * <p>
	 * A job message that comes at the latest start time or later gives the report in this call: the run is failed with
	 * {@link LatestStart#TOO_LATE} and with the alias of each node, and it gets no thread.
	 * <p>
	 * The thread examines the full workflow before the first request of the run. With 1 mistake or more, the run is failed:
	 * the intake reports its end with all errors and with the alias of each node, and the run sends nothing. A run without a
	 * mistake executes on the same thread until its end, and each branch of a Parallel gets a thread of its own.
	 * <p>
	 * The wait for the thread and the examination of a large workflow need time. So the thread compares the latest start time
	 * again after the examination and directly before the start of the flow. A run that comes to its flow at this time or
	 * later sends nothing and is failed with {@link LatestStart#TOO_LATE}, also when its workflow has mistakes. The same
	 * applies to a run whose scripts still wait for the script engine at this time. A run that something stopped before keeps
	 * this first reason.
	 * <p>
	 * An exception or a fault of the JVM is an internal error, also in the examination and before it. The run is then failed
	 * with {@code internal-error}. This also applies when the JVM has no memory for the report of the end: the call makes a
	 * report for this case before it starts the thread. The end of the thread closes the key of the run in each case, and
	 * {@link #stopOpenRuns} can close it earlier.
	 * <p>
	 * After the return of this call, {@link #stop} finds the run until its end.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 * @throws RuntimeException when the thread of the run does not start, or when the report of a late run fails. An
	 *                          {@link Error} of the JVM, for example of a full memory, comes out in the same way. The caller
	 *                          then ends the run.
	 */
	public void start(byte[] jobMessage) {
		// Before the key of the run is open, so that no missing memory for this object leaves the key open.
		OpenRun open = new OpenRun(reports);
		accept(jobMessage).ifPresent(accepted -> startThread(accepted, open));
	}

	/**
	 * Stops 1 run, because an OpenCelium user wants it. The call does not wait for the end of the run, which comes as a
	 * report. A run whose flow did not start yet sends nothing, and the report of its end is its only one. When the
	 * examination of its workflow finds mistakes, this report has them too. Each other run starts no new node and no new
	 * script, and it sends no new request, but an open request or script comes to its end. A second stop changes nothing. A
	 * stop of a run that the engine does not have, or not any more, has no effect.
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
	 * Stops open runs for a reason of their process. No new node and no new script of these runs starts, and no new request
	 * goes out, but an open request or script comes to its end. A run that waits for its start sends nothing. Each run gives
	 * the report of its end: with this reason, or with an earlier one.
	 * <ul>
	 * <li>{@link ProcessStopReason#PROCESS_ENDED}: the call waits until each of the runs ended, 30 seconds or less. The end of
	 * each run is reported before the return of the call. A run whose request or script is still open after 30 seconds ends
	 * then, and also a run whose thread did not work until then. Its key is closed, and it gives no report later.</li>
	 * <li>{@link ProcessStopReason#DATABASE_LOST}: the call returns at once. Each run ends with its last open request or
	 * script, also when this takes longer than 30 seconds. A run that waits for its start ends with the next work of its
	 * thread.</li>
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
	 * does it later. The run gets no report then, because the caller of the intake gets the failure and ends the run.
	 */
	private void startThread(OpenedJobMessage accepted, OpenRun open) {
		String run = accepted.message().run();
		try {
			open.setKey(accepted.key());
			open.setNodes(run, List.copyOf(accepted.message().nodes().keySet()));
			openRuns.put(run, open);
			threads.newThread(() -> run(accepted, open)).start();
		}
		catch (RuntimeException | Error failure) {
			accepted.key().close();
			open.endWithoutAThread();
			openRuns.remove(run, open);
			throw failure;
		}
	}

	/**
	 * The work of the thread of 1 run. Each step gives its own internal error to the report of the end. Without memory, this
	 * work can fail too, and only such a failure comes to the end of the method. The run then gets the end that exists since
	 * its start, and the application log has the cause with the error ID of this end.
	 */
	private void run(OpenedJobMessage accepted, OpenRun open) {
		String run = accepted.message().run();
		try (RunKey _ = accepted.key()) {
			executeOrEnd(accepted, open);
		}
		catch (RuntimeException | Error failure) {
			open.logTheFailure(run, failure);
		}
		finally {
			open.endWithItsThread(run);
			openRuns.remove(run, open);
		}
	}

	/**
	 * Examines the workflow and executes the run. A run that must not execute ends here: the first reason decides its end, so
	 * a stop comes before the latest start time, and this time comes before the mistakes of the workflow.
	 */
	private void executeOrEnd(OpenedJobMessage accepted, OpenRun open) {
		JobMessage message = accepted.message();
		// 1 object for the 2 steps, because the execution runs the scripts that the preparation compiled.
		Optional<ScriptRunner> scripts;
		// Without a result, the latest start time came during the examination.
		Optional<List<ReportedError>> mistakes;
		try {
			scripts = preparation.scriptsOf(message, open.stopSign().ofTheRequests());
			mistakes = preparation.errorsOf(message, scripts, clock);
		}
		catch (RuntimeException | Error defect) {
			open.endBeforeTheFlow(message.run(), List.of(InternalErrors.ofRun(message.run(), defect)));
			return;
		}
		if (open.stopSign().isSet()) {
			open.endBeforeTheFlow(message.run(), mistakes.orElse(List.of()));
		}
		else if (mistakes.isEmpty() || LatestStart.isOver(message, clock)) {
			open.endBeforeTheFlow(message.run(), List.of(LatestStart.TOO_LATE));
		}
		else if (mistakes.get().isEmpty()) {
			execution.execute(accepted, scripts, open.stopSign(), clock, open, threads);
		}
		else {
			open.endBeforeTheFlow(message.run(), mistakes.get());
		}
	}

	/**
	 * Opens the job message and examines the latest start time for the first time. It reports a job message that it cannot
	 * open, when the bytes still name a run. A job message that comes too late is no refused one: the call closes the key of
	 * its run and then reports the failed run.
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
		JobMessage message = opened.get().message();
		if (!LatestStart.isOver(message, clock)) {
			return opened;
		}
		opened.get().key().close();
		reports.runEnded(new RunEndReport(message.run(), RunEndState.FAILED, List.of(LatestStart.TOO_LATE),
				List.copyOf(message.nodes().keySet())));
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
