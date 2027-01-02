package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;
import java.util.function.Predicate;
import java.util.stream.Stream;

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
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;
import io.opencelium.execution.secrets.RunKey;
import io.opencelium.execution.secrets.SavedValueCipher;
import io.opencelium.execution.state.SavedState;
import io.opencelium.execution.state.StoredRun;
import io.opencelium.execution.state.WorkingFile;
import io.opencelium.execution.state.WorkingFileException;

public final class RunIntake {

	private static final Log LOG = LogFactory.getLog(RunIntake.class);

	private static final Duration LONGEST_WAIT_AT_THE_END_OF_THE_PROCESS = Duration.ofSeconds(30);

	/** With a wrong database, core has other keys at this start, and the right ones again at a later start. */
	private static final Duration TIME_TO_GIVE_THE_RIGHT_KEYS = Duration.ofDays(1);

	private static final ReportedError TOO_MANY_CRASHES = new ReportedError(null, null, "too-many-crashes", null,
			"The process of OpenCelium crashed too many times while the run was open, so the run does not continue."
					+ " The cause can be another run.");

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
		// Each open run, because none of them can save what it does next.
		workingFile.onRefusedWrite(() -> stopEach(_ -> true, ProcessStopReason.WRITE_REFUSED));
	}

	public void start(byte[] jobMessage) {
		// Before the key of the run is open, so that no missing memory for this object leaves the key open.
		OpenRun open = new OpenRun(reports);
		accept(jobMessage).ifPresent(accepted -> startThread(accepted, jobMessage, open, Optional.empty()));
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

	/** Without this, the engine must get no new run. */
	public boolean canWrite() {
		return workingFile.canWrite();
	}

	/**
	 * The runs that an earlier process saved. Each of them needs 1 {@link #answer}. A run whose saved data is not usable
	 * is not in the list.
	 */
	public List<SavedRun> savedRuns() {
		return workingFile.savedRuns().stream().map(this::savedRunOf).flatMap(Optional::stream).toList();
	}

	public void answer(String run, SavedRunAnswer answer) {
		switch (answer) {
			case SavedRunAnswer.Continue() -> continueTheSavedRun(run);
			case SavedRunAnswer.End(RunEndState state, List<ReportedError> errors) -> endTheSavedRun(run, state, errors);
			case SavedRunAnswer.Delete() -> workingFile.deleteRun(run);
		}
	}

	/**
	 * With {@link ProcessStopReason#PROCESS_ENDED}, each of these runs is over before the return: its end is reported,
	 * or it stays open for the next process. The application then writes the last states.
	 */
	public void stopOpenRuns(Predicate<String> runs, ProcessStopReason reason) {
		Instant limit = clock.instant().plus(LONGEST_WAIT_AT_THE_END_OF_THE_PROCESS);
		Map<String, OpenRun> withoutAnEnd = stopEach(runs, reason);
		if (reason == ProcessStopReason.PROCESS_ENDED) {
			// Only after the stop signs: this waits for the disk, and no next request must go out in the meantime.
			removeTheCrashMarks();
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

	private void removeTheCrashMarks() {
		try {
			workingFile.removeCrashMarks();
		}
		catch (WorkingFileException _) {
			// The runs must stop also without this write. The next start then counts 1 crash for each open run.
		}
	}

	private void removeCrashMark(String run) {
		try {
			workingFile.removeCrashMark(run);
		}
		catch (WorkingFileException _) {
			// The start of the process or the end of a run must go on without this write.
			// A later crash then also counts for this run.
		}
	}

	/** Empty for a run whose saved data is not usable. */
	private Optional<SavedRun> savedRunOf(StoredRun stored) {
		Optional<OpenedJobMessage> opened = jobMessages.open(workingFile.jobMessageOf(stored.id()));
		if (opened.isEmpty()) {
			logNotUsable(stored.id(), "The job message does not open.");
			Instant lastSaved = stored.lastSavedAt();
			if (lastSaved == null || !clock.instant().isBefore(lastSaved.plus(TIME_TO_GIVE_THE_RIGHT_KEYS))) {
				deleteNotUsable(stored.id());
			}
			else {
				removeCrashMark(stored.id());
			}
			return Optional.empty();
		}
		try (RunKey key = opened.get().key()) {
			JobMessage message = opened.get().message();
			Optional<String> damage = damageOf(stored, message, key);
			if (damage.isPresent()) {
				logNotUsable(stored.id(), damage.get());
				deleteNotUsable(stored.id());
				return Optional.empty();
			}
			Instant last = stored.lastSavedAt() != null ? stored.lastSavedAt() : message.startBefore();
			return Optional.of(new SavedRun(stored.id(), message.tenant(), withThisContinuation(stored.restarts()),
					last.plus(Duration.ofHours(message.limits().maxDowntimeHours())),
					stored.crashes() < message.limits().maxCrashes() ? null : TOO_MANY_CRASHES));
		}
	}

	private static int withThisContinuation(int restarts) {
		return restarts + 1;
	}

	/** Why the saved data of the run is not usable. A failure that is no damage goes to the caller. */
	private Optional<String> damageOf(StoredRun stored, JobMessage message, RunKey key) {
		// A signed job message also opens in the row of another run, and the run would then execute the workflow of
		// another run or tenant.
		if (!message.run().equals(stored.id()) || !message.tenant().value().equals(stored.tenant())) {
			return Optional.of("The job message belongs to another run or tenant.");
		}
		try {
			SavedSteps.decryptEach(savedStateOf(stored.id()), new SavedValueCipher(stored.id(), key));
			return Optional.empty();
		}
		catch (RuntimeException failure) {
			if (failure instanceof WorkingFileException ofTheFile && !ofTheFile.isDamage()) {
				throw failure;
			}
			return Optional.of("A value is damaged." + InternalErrors.linesOf(failure));
		}
	}

	private static void logNotUsable(String run, String cause) {
		LOG.error("The saved data of the run " + run + " is not usable. " + cause);
	}

	/** Core ends such a run from its run record, as a run without saved data. */
	private void deleteNotUsable(String run) {
		try {
			workingFile.deleteRun(run);
		}
		catch (WorkingFileException failure) {
			// A delete that the disk refuses must not stop the start, and the file tries it again later.
			if (!failure.isRefusedWrite()) {
				throw failure;
			}
		}
	}

	private void continueTheSavedRun(String run) {
		SavedState saved = savedStateOf(run);
		// Before the key of the run is open, as in the start of a new run.
		OpenRun open = new OpenRun(reports);
		startThread(openedAgain(run, saved), saved.jobMessage(), open, Optional.of(saved));
	}

	/** Gives core the states of the run again and then its end. The data stays until core confirms the end. */
	private void endTheSavedRun(String run, RunEndState state, List<ReportedError> reasons) {
		SavedState saved = savedStateOf(run);
		OpenedJobMessage opened = openedAgain(run, saved);
		try (RunKey key = opened.key()) {
			JobMessage message = opened.message();
			List<String> aliases = List.copyOf(message.nodes().keySet());
			List<ReportedError> errors = reasons;
			List<ReportedError> acceptedErrors = List.of();
			if (saved.startedAt() != null) {
				SavedSteps steps = new SavedSteps(run, saved, new SavedValueCipher(run, key), clock);
				reports.runStarted(run, aliases, saved.startedAt());
				steps.giveTheStates(message.order(), reports);
				errors = Stream.concat(reasons.stream(), steps.failures().stream()).toList();
				acceptedErrors = steps.acceptedErrors();
			}
			FlowEnd end = FlowEnd.limited(state, errors, acceptedErrors);
			reports.runEnded(new RunEndReport(run, end.state(), end.errors(), end.acceptedErrors(),
					saved.startedAt() == null ? aliases : List.of()));
		}
		removeCrashMark(run);
	}

	private SavedState savedStateOf(String run) {
		SavedState saved = workingFile.stateOf(run);
		if (saved == null) {
			throw new IllegalStateException("The working file does not have the run " + run + ".");
		}
		return saved;
	}

	private OpenedJobMessage openedAgain(String run, SavedState saved) {
		return jobMessages.open(saved.jobMessage())
			.orElseThrow(() -> new IllegalStateException("The saved job message of the run " + run + " does not open."));
	}

	private void startThread(OpenedJobMessage accepted, byte[] jobMessage, OpenRun open, Optional<SavedState> saved) {
		String run = accepted.message().run();
		try {
			open.setKey(accepted.key());
			open.setNodes(run, List.copyOf(accepted.message().nodes().keySet()));
			// Before the write, so that a stop during the write reaches the run.
			openRuns.put(run, open);
			// Before the thread, so that the disk has the run before the run sends a request.
			if (saved.isEmpty()) {
				workingFile.saveRun(run, accepted.message().tenant().value(), jobMessage);
			}
			else {
				workingFile.saveRestart(run, withThisContinuation(saved.get().restarts()));
			}
			threads.newThread(() -> run(accepted, open, saved)).start();
		}
		catch (RuntimeException | Error failure) {
			// Without a thread, nothing does this later. The run gets no report here, because the caller gets the
			// failure and ends the run.
			accepted.key().close();
			if (saved.isEmpty() && failure instanceof WorkingFileException refused && refused.isRefusedWrite()) {
				// The refused write gave the stop sign its reason, and the file has nothing of the run.
				try {
					open.endBeforeTheFlow(run, List.of());
				}
				finally {
					openRuns.remove(run, open);
				}
				return;
			}
			open.endWithoutAThread();
			openRuns.remove(run, open);
			// A saved run keeps its data for the next start.
			if (saved.isEmpty()) {
				deleteAfter(failure, run);
			}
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

	private void run(OpenedJobMessage accepted, OpenRun open, Optional<SavedState> saved) {
		String run = accepted.message().run();
		try (RunKey _ = accepted.key()) {
			// A saved run whose flow did not start is as a new one, also for its latest start time.
			saved.filter(state -> state.startedAt() != null)
				.ifPresentOrElse(state -> continueTheFlow(accepted, open, state), () -> executeOrEnd(accepted, open));
		}
		catch (RuntimeException | Error failure) {
			open.logTheFailure(run, failure);
		}
		finally {
			open.endWithItsThread(run);
			openRuns.remove(run, open);
			removeCrashMark(run);
		}
	}

	private void continueTheFlow(OpenedJobMessage accepted, OpenRun open, SavedState saved) {
		JobMessage message = accepted.message();
		// First, so that core also gets an end when the engine cannot continue the run.
		open.runStarted(message.run(), List.copyOf(message.nodes().keySet()), saved.startedAt());
		Optional<ScriptRunner> scripts = preparation.scriptsOf(message, open.stopSign().ofTheRequests());
		// Only so that the scripts are compiled again: the first start examined the workflow. At the time of that start,
		// because the latest start time would end the examination now.
		preparation.errorsOf(message, scripts, Clock.fixed(saved.startedAt(), ZoneOffset.UTC));
		execution.execute(accepted, scripts, open.stopSign(), clock, open, threads, workingFile, Optional.of(saved));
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
			execution.execute(accepted, scripts, open.stopSign(), clock, open, threads, workingFile, Optional.empty());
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
