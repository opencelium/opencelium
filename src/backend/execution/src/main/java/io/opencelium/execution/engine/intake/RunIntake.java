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
import io.opencelium.execution.engine.SavedRun;
import io.opencelium.execution.engine.SavedRunAnswer;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;
import io.opencelium.execution.secrets.RunKey;
import io.opencelium.execution.state.WorkingFile;

public final class RunIntake {

	private static final Log LOG = LogFactory.getLog(RunIntake.class);

	private static final Duration LONGEST_WAIT_AT_THE_END_OF_THE_PROCESS = Duration.ofSeconds(30);

	private final JobMessageOpen jobMessages;

	private final WorkingFile workingFile;

	private final RunReports reports;

	private final Clock clock;

	private final RunPreparation preparation;

	private final RunExecution execution;

	private final ThreadFactory threads;

	/** By run ID. A removal must compare the open run too, because a second job message can have the same run ID. */
	private final Map<String, OpenRun> openRuns = new ConcurrentHashMap<>();

	public RunIntake(JobMessageOpen jobMessages, WorkingFile workingFile, RunReports reports, Clock clock,
			RunPreparation preparation, RunExecution execution, ThreadFactory threads) {
		this.jobMessages = jobMessages;
		this.workingFile = workingFile;
		this.reports = reports;
		this.clock = clock;
		this.preparation = preparation;
		this.execution = execution;
		this.threads = threads;
	}

	public void start(byte[] jobMessage) {
		// Before the key of the run is open, so that no missing memory for this object leaves the key open.
		OpenRun open = new OpenRun(reports);
		accept(jobMessage).ifPresent(accepted -> startThread(accepted, jobMessage, open));
	}

	public void stop(String run) {
		OpenRun open = openRuns.get(run);
		if (open != null) {
			open.stopSign().stopByUser();
		}
	}

	/** The run record has the end state, so the data of the run in the working file has no more use. */
	public void confirmEnd(String run) {
		workingFile.deleteRun(run);
	}

	public List<SavedRun> savedRuns() {
		throw new UnsupportedOperationException();
	}

	public void answer(String run, SavedRunAnswer answer) {
		throw new UnsupportedOperationException();
	}

	/**
	 * With {@link ProcessStopReason#PROCESS_ENDED}, the end of each of these runs must be reported before the return:
	 * the application then writes the last states.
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

	private Map<String, OpenRun> stopEach(Predicate<String> runs, ProcessStopReason reason) {
		Map<String, OpenRun> withoutAnEnd = new HashMap<>();
		openRuns.forEach((run, open) -> {
			if (runs.test(run) && open.stopByProcess(reason)) {
				withoutAnEnd.put(run, open);
			}
		});
		return withoutAnEnd;
	}

	private void startThread(OpenedJobMessage accepted, byte[] jobMessage, OpenRun open) {
		String run = accepted.message().run();
		try {
			open.setKey(accepted.key());
			open.setNodes(run, List.copyOf(accepted.message().nodes().keySet()));
			// Before the write, so that a stop during the write reaches the run.
			openRuns.put(run, open);
			// Before the thread, so that the disk has the run before the run sends a request.
			workingFile.saveRun(run, accepted.message().tenant().value(), jobMessage);
			threads.newThread(() -> run(accepted, open)).start();
		}
		catch (RuntimeException | Error failure) {
			// Without a thread, nothing does this later. The run gets no report here, because the caller gets the
			// failure and ends the run.
			accepted.key().close();
			open.endWithoutAThread();
			openRuns.remove(run, open);
			deleteAfter(failure, run);
			throw failure;
		}
	}

	/** Without a report of the end, nobody confirms it. */
	private void deleteAfter(Throwable failure, String run) {
		try {
			workingFile.deleteRun(run);
		}
		catch (RuntimeException | Error alsoFailed) {
			failure.addSuppressed(alsoFailed);
		}
	}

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

	private void executeOrEnd(OpenedJobMessage accepted, OpenRun open) {
		JobMessage message = accepted.message();
		// 1 object for the 2 steps, because the execution runs the scripts that the preparation compiled.
		Optional<ScriptRunner> scripts;
		Optional<List<ReportedError>> mistakes;
		try {
			scripts = preparation.scriptsOf(message, open.stopSign().ofTheRequests());
			mistakes = preparation.errorsOf(message, scripts, clock);
		}
		catch (RuntimeException | Error defect) {
			open.endBeforeTheFlow(message.run(), List.of(InternalErrors.ofRun(message.run(), defect)));
			return;
		}
		// The order decides the error: a stop, then a late start, and only then the mistakes, because a repair of the
		// workflow does not help against a late start.
		if (open.stopSign().isSet()) {
			open.endBeforeTheFlow(message.run(), mistakes.orElse(List.of()));
		}
		else if (mistakes.isEmpty() || LatestStart.isOver(message, clock)) {
			open.endBeforeTheFlow(message.run(), List.of(LatestStart.TOO_LATE));
		}
		else if (mistakes.get().isEmpty()) {
			execution.execute(accepted, scripts, open.stopSign(), clock, open, threads, workingFile);
		}
		else {
			open.endBeforeTheFlow(message.run(), mistakes.get());
		}
	}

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

	private void refuse(byte[] jobMessage) {
		Optional<JobMessageStart> start = JobMessageStart.readFrom(jobMessage);
		if (start.isEmpty()) {
			LOG.warn("The engine refused a job message that names no run.");
			return;
		}
		// An unknown format number shows an engine that is older than core, and a known one shows changed bytes or
		// another key. A run ID has only lower-case letters and digits, so changed bytes cannot forge a log line.
		LOG.warn("The engine refused the job message of the run " + start.get().run() + " with the format number "
				+ start.get().format() + ".");
		reports.jobMessageRefused(start.get().run());
	}

}
