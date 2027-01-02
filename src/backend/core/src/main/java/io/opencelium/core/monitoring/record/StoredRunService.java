package io.opencelium.core.monitoring.record;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mapping.MappingException;
import org.springframework.stereotype.Service;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunAtItsTurn;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunNode;
import io.opencelium.core.monitoring.RunOfATrigger;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunState;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.RunsOfASchedule;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.monitoring.StopRequest;
import io.opencelium.core.monitoring.TurnDecision;
import io.opencelium.core.monitoring.WaitReason;
import io.opencelium.core.monitoring.WaitReasons;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.monitoring.WorkflowOfRun;
import io.opencelium.core.monitoring.record.RunDocument.StoredError;
import io.opencelium.core.monitoring.record.RunDocument.StoredNode;
import io.opencelium.core.monitoring.record.RunDocument.StoredSchedule;
import io.opencelium.core.monitoring.record.RunDocument.StoredWebhook;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;
import io.opencelium.execution.engine.SavedRunAnswer;

@Service
class StoredRunService implements RunService {

	private static final Log log = LogFactory.getLog(StoredRunService.class);

	private static final int ID_BYTES = 16;

	/** The next run ID must not be guessable from the last one, so that a run ID shows nothing about another run. */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final HexFormat ID_FORM = HexFormat.of();

	private static final RunError START_TOO_LATE = new RunError("start-too-late",
			"The run did not start before its latest start time.");

	/** Later, for example after a stop of core, core cannot know why the run waited until its latest start time. */
	private static final Duration LONGEST_TIME_WITH_A_REASON = Duration.ofMinutes(1);

	private static final ReportedError DOWNTIME_TOO_LONG = new ReportedError(null, null,
			ProcessEnded.DOWNTIME_TOO_LONG.code(), null, ProcessEnded.DOWNTIME_TOO_LONG.message());

	private static final int MOST_TRIES = 10;

	/** Only 1 run is necessary. The others are for the case that core cannot read the newest ones. */
	private static final int MOST_EXAMINED_RUNS_OF_A_WEBHOOK = 10;

	private final RunRepository runs;

	private final OpenRuns openRuns;

	private final WorkflowLookup workflows;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	private final WaitReasons waitReasons;

	/** A run with a turn after this time got it in this process. */
	private final Instant startedAt;

	private final Set<String> damaged = ConcurrentHashMap.newKeySet();

	private final Set<String> leftOut = ConcurrentHashMap.newKeySet();

	StoredRunService(RunRepository runs, OpenRuns openRuns, WorkflowLookup workflows, CurrentTenant currentTenant,
			Clock clock, WaitReasons waitReasons) {
		this.runs = runs;
		this.openRuns = openRuns;
		this.workflows = workflows;
		this.currentTenant = currentTenant;
		this.clock = clock;
		this.waitReasons = waitReasons;
		this.startedAt = now();
	}

	@Override
	public String newRunId() {
		byte[] bytes = new byte[ID_BYTES];
		RANDOM.nextBytes(bytes);
		return ID_FORM.formatHex(bytes);
	}

	@Override
	public Optional<RunView> keepWaiting(String newRun, String workflowKey, String workflowName,
			@Nullable String senderId, StartedBy startedBy, Instant requestedAt, Instant startBefore, boolean reserve) {
		if (startedBy.hasSender()) {
			Objects.requireNonNull(senderId, "senderId");
		}
		RunDocument run = new RunDocument(newRun, currentTenant.get().value(), workflowKey, workflowName, null,
				startedBy.kind(), RunDocument.usernameOf(startedBy), StoredSchedule.of(startedBy),
				StoredWebhook.of(startedBy), senderId, RunState.WAITING.text(),
				requestedAt.truncatedTo(ChronoUnit.MILLIS), startBefore.truncatedTo(ChronoUnit.MILLIS), null,
				reserve ? workflowKey : null, null, null, null, null, null, null, null, null, null, List.of());
		// Asked before the write: a failure after it gives the caller an error for a run that exists.
		WaitReason reason = waitReasons.current().orElse(null);
		return runs.insert(run) ? Optional.of(viewOf(run, reason)) : Optional.empty();
	}

	@Override
	public boolean hasRunOf(String schedule, Instant dueAt) {
		return runs.hasRunOf(schedule, dueAt);
	}

	@Override
	public Map<String, RunsOfASchedule> findRunsOf(Set<String> schedules) {
		Map<String, RunsOfASchedule> found = new HashMap<>();
		runs.forEachNewestOfSchedules(schedules, RunsOfASchedule.MOST_EXAMINED_RUNS,
				(schedule, newestFirst) -> found.put(schedule,
						RunsOfASchedule
							.of(newestFirst.stream().map(this::ofItsTrigger).flatMap(Optional::stream).toList())),
				run -> logLeftOut(run, MappingException.class));
		return found;
	}

	@Override
	public Map<String, RunOfATrigger> findLastRunsOf(Set<String> webhooks) {
		Map<String, RunOfATrigger> found = new HashMap<>();
		runs.forEachNewestOfWebhooks(webhooks, MOST_EXAMINED_RUNS_OF_A_WEBHOOK,
				(webhook, newestFirst) -> newestFirst.stream()
					.map(this::ofItsTrigger)
					.flatMap(Optional::stream)
					.findFirst()
					.ifPresent(lastRun -> found.put(webhook, lastRun)),
				run -> logLeftOut(run, MappingException.class));
		return found;
	}

	/** Empty for a damaged run record: an exception would hide each schedule or each webhook of the list. */
	private Optional<RunOfATrigger> ofItsTrigger(RunDocument stored) {
		try {
			return Optional.of(new RunOfATrigger(stored.id(), Objects.requireNonNull(stored.requestedAt()),
					calculatedStateOf(stored)));
		}
		catch (RuntimeException failure) {
			logLeftOut(stored.id(), failure.getClass());
			return Optional.empty();
		}
	}

	/** Only the class of the failure: its text can quote a value. */
	private void logLeftOut(String run, Class<? extends RuntimeException> failure) {
		if (leftOut.add(run)) {
			log.error("The run record of the run " + run + " is damaged (" + failure.getSimpleName() + "), so its schedule"
					+ " or its webhook leaves it out of its last runs.");
		}
	}

	@Override
	public Optional<WaitingRun> findNextWaiting(Set<String> without, Set<String> withoutWorkflows) {
		return runs.findOldestWaiting(now(), without, withoutWorkflows);
	}

	@Override
	public void keepCalculatedEnds() {
		keepCalculatedEnds(runs.findWithACalculatedEnd(now()));
	}

	@Override
	public Set<String> findWorkflowsWithAnOpenRun() {
		keepCalculatedEnds();
		return runs.findWorkflowsWithAnOpenRun(now());
	}

	@Override
	public boolean hasWaitingOrOpenRun(String workflowKey) {
		keepCalculatedEnds(runs.findWithACalculatedEndOf(workflowKey, now()));
		return runs.hasRunWithoutAnEnd(workflowKey);
	}

	@Override
	public boolean hasAnOpenRun() {
		return runs.hasAnOpenRun();
	}

	/** 1 question for the reason for all of them: each question reads the settings and the worker list. */
	private void keepCalculatedEnds(List<String> found) {
		if (!found.isEmpty()) {
			WaitReason reason = waitReasons.current().orElse(null);
			found.forEach(run -> keepCalculatedEnd(run, reason));
		}
	}

	private void keepCalculatedEnd(String run, @Nullable WaitReason reason) {
		// The engine gives this end, because only it has the states of the nodes.
		if (openRuns.isASavedRun(run)) {
			return;
		}
		try {
			runs.findById(run).ifPresent(stored -> {
				RunView calculated = viewOf(stored, reason);
				// A sign of life can come after the search.
				if (calculated.state().isEnd()) {
					runs.keepCalculatedEnd(stored, calculated);
				}
			});
		}
		catch (MappingException _) {
			logDamaged(run);
		}
	}

	private void logDamaged(String run) {
		if (damaged.add(run)) {
			log.error("The run record of the run " + run + " is damaged, so core cannot write its end. The run can hold the"
					+ " next run or each start of its workflow, and also a place of its tenant.");
		}
	}

	@Override
	public long countWaiting(int most) {
		return runs.countWaiting(now(), most);
	}

	@Override
	public long countWaitingOf(String workflowKey, int most) {
		return runs.countWaitingOf(workflowKey, now(), most);
	}

	@Override
	public Optional<RunAtItsTurn> giveTurn(String run, Duration longestDowntime) {
		return open(runs.giveTurn(run, now(), longestDowntime), longestDowntime);
	}

	@Override
	public boolean hasAFreePlace(int mostOpenRuns, Set<String> inTheirTurn) {
		return inTheirTurn.size() + runs.countReservedPlaces(inTheirTurn, mostOpenRuns) < mostOpenRuns;
	}

	@Override
	public TurnDecision giveTurnWithReservations(WaitingRun run, boolean ofTheWorkflow, OptionalInt mostOpenRuns,
			Duration longestDowntime) {
		for (int tries = 1;; tries++) {
			OptionalInt place = OptionalInt.empty();
			if (mostOpenRuns.isPresent()) {
				place = findFreePlace(mostOpenRuns.getAsInt());
				if (place.isEmpty()) {
					return new TurnDecision.TenantAtItsLimit();
				}
			}
			try {
				return TurnDecision.of(open(
						runs.giveTurnWithReservations(run, ofTheWorkflow, place, now(), longestDowntime),
						longestDowntime));
			}
			catch (DuplicateKeyException refused) {
				if (ofTheWorkflow && runs.isReservedByAnotherRun(run)) {
					return new TurnDecision.WorkflowReserved();
				}
				// The place has another run now, or the run with the workflow ended after the refusal.
				if (tries == MOST_TRIES) {
					throw refused;
				}
			}
		}
	}

	/**
	 * After an admin made the limit lower, a run can have a number above it, so the count of all reserved places
	 * decides first. Always the lowest free number: 2 core instances with 1 last place then want the same one, and the
	 * database refuses 1 of them.
	 */
	private OptionalInt findFreePlace(int mostOpenRuns) {
		Set<Integer> reserved = runs.findReservedPlaces();
		return reserved.size() >= mostOpenRuns ? OptionalInt.empty()
				: IntStream.rangeClosed(1, mostOpenRuns).filter(number -> !reserved.contains(number)).findFirst();
	}

	private Optional<RunAtItsTurn> open(Optional<RunDocument> stored, Duration longestDowntime) {
		// A damaged run record fails here. No engine gets its run, so the run must not get signs of life for all time.
		Optional<RunAtItsTurn> run = stored.map(StoredRunService::atItsTurn);
		run.ifPresent(open -> openRuns.add(open.run(), currentTenant.get(), longestDowntime, null));
		return run;
	}

	private static RunAtItsTurn atItsTurn(RunDocument stored) {
		return new RunAtItsTurn(stored.id(), stored.workflowKey(), stored.senderId(), stored.toStartedBy(),
				stored.startBefore());
	}

	@Override
	public void keepWorkflow(String run, WorkflowRevision workflow) {
		if (!runs.keepWorkflow(run, workflow)) {
			throw new IllegalStateException("The run ended during its turn.");
		}
	}

	@Override
	public void failAtTheTurn(String run, List<RunError> errors) {
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("A failed run has at least 1 error.");
		}
		// First, also for a write that fails: without signs of life, a read shows the run as failed after its downtime.
		openRuns.remove(run);
		runs.failWaiting(run, now(), errors);
	}

	@Override
	public void keepSavedRuns(Set<String> saved) {
		openRuns.keepSavedRuns(saved);
	}

	@Override
	public void forgetSavedRun(String run) {
		openRuns.forgetSavedRun(run);
	}

	@Override
	public void endSavedRunWithoutTheEngine(String run) {
		if (endWithoutSavedData(run)) {
			openRuns.forgetSavedRun(run);
		}
	}

	@Override
	public Optional<SavedRunAnswer> answerForASavedRun(String run, int restarts, Instant longestDowntimeEnd,
			@Nullable ReportedError reason) {
		Optional<RunDocument> found = runs.findById(run);
		if (found.isEmpty()) {
			// A database can lose its newest run records, for example after a return to a backup, and get them again.
			return clock.instant().isBefore(longestDowntimeEnd) ? Optional.empty() : deleteSavedRun(run);
		}
		RunDocument stored = found.get();
		RunView current = viewOf(stored);
		if (storedStateOf(stored).isEnd() || !hadItsTurn(stored) && current.state().isEnd()) {
			// This writes nothing when the run record has its end already.
			runs.keepCalculatedEnd(stored, current);
			return deleteSavedRun(run);
		}
		Duration longestDowntime = SignOfLife.longestDowntimeOf(stored);
		if (current.stop() != null) {
			return endWithoutWork(stored, longestDowntime, RunEndState.STOPPED, List.of());
		}
		if (current.state().isEnd()) {
			return endWithoutWork(stored, longestDowntime, RunEndState.FAILED, List.of(DOWNTIME_TOO_LONG));
		}
		if (reason != null) {
			return endWithoutWork(stored, longestDowntime, RunEndState.FAILED, List.of(reason));
		}
		// A stop or an end after the read wins: the next call then sees it.
		if (!runs.keepContinued(run, restarts, longestDowntime)) {
			return Optional.empty();
		}
		openRuns.forgetSavedRun(run);
		openRuns.add(run, currentTenant.get(), longestDowntime, null);
		return Optional.of(new SavedRunAnswer.Continue());
	}

	private Optional<SavedRunAnswer> deleteSavedRun(String run) {
		openRuns.forgetSavedRun(run);
		return Optional.of(new SavedRunAnswer.Delete());
	}

	/** The run ends at its last sign of life, because it did nothing later. */
	private Optional<SavedRunAnswer> endWithoutWork(RunDocument stored, Duration longestDowntime, RunEndState state,
			List<ReportedError> errors) {
		openRuns.add(stored.id(), currentTenant.get(), longestDowntime, SignOfLife.lastOf(stored));
		return Optional.of(new SavedRunAnswer.End(state, errors));
	}

	@Override
	public boolean endRunsWithoutSavedData(Set<String> saved) {
		boolean done = true;
		for (String run : runs.findOpenRunsOfThisProcess(startedAt)) {
			if (!saved.contains(run) && !openRuns.has(run)) {
				done &= endWithoutSavedData(run);
			}
		}
		return done;
	}

	private boolean endWithoutSavedData(String run) {
		try {
			Optional<RunDocument> found = runs.findById(run);
			if (found.isEmpty()) {
				return true;
			}
			RunDocument stored = found.get();
			RunView current = viewOf(stored);
			if (storedStateOf(stored).isEnd()) {
				return true;
			}
			RunView end = current;
			if (!current.state().isEnd()) {
				end = current.stop() == null
						? viewOfACutOff(stored, RunState.FAILED, List.of(errorWithoutSavedData(stored)))
						: viewOfACutOff(stored, RunState.STOPPED, List.of());
			}
			return runs.keepEndWithoutSavedData(stored, end);
		}
		catch (MappingException _) {
			logDamaged(run);
			return true;
		}
	}

	/** A run that started had its data in the working file. The engine possibly never got another one. */
	private static RunError errorWithoutSavedData(RunDocument stored) {
		return stored.startedAt() == null ? ProcessEnded.OF_THE_FULL_RUN
				: RunError.of(ReportedError.SAVED_DATA_NOT_USABLE);
	}

	/** In the precision of the database, so that a later read gives the same time. */
	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MILLIS);
	}

	/** The start of a run gives no access to its run record: only the access level on the workflow counts. */
	Optional<RunView> read(UserPrincipal reader, String run) {
		return runs.findById(run)
			.filter(stored -> workflows.findForRead(reader, stored.workflowKey()).isPresent())
			.map(this::viewOf);
	}

	@Override
	public boolean canStop(UserPrincipal sender, String run) {
		return runs.findById(run)
			.filter(stored -> workflows.findForStop(sender, stored.workflowKey()).isPresent())
			.isPresent();
	}

	@Override
	public Optional<RunView> keepStop(String run, String username) {
		StopRequest stop = new StopRequest(username, now());
		if (runs.stopBeforeTheTurn(run, stop)) {
			return runs.findById(run).map(this::viewOf);
		}
		// The run cannot lose its turn again, so no later stop needs the first write.
		Optional<RunView> stopped = tryToKeepStop(run, stop);
		if (stopped.isPresent() && stopped.get().stop() == null) {
			// A core instance whose clock is behind gave the run its turn between the refused stop and the read. A run
			// gets only 1 turn, so the second try finds an open run or its end.
			stopped = tryToKeepStop(run, stop);
		}
		return stopped;
	}

	private Optional<RunView> tryToKeepStop(String run, StopRequest stop) {
		boolean kept = runs.keepStop(run, stop);
		return runs.findById(run).map(this::viewOf).filter(current -> kept || !current.state().isEnd());
	}

	private RunView viewOf(RunDocument stored) {
		// Asked outside of the examination of the run record: a database without an answer is no damaged run record.
		boolean withoutATurn = !hadItsTurn(stored) && RunState.WAITING.text().equals(stored.state());
		return viewOf(stored, withoutATurn ? waitReasons.current().orElse(null) : null);
	}

	private RunView viewOf(RunDocument stored, @Nullable WaitReason reason) {
		try {
			return calculatedViewOf(stored, reason);
		}
		catch (RuntimeException failure) {
			// Without the text and the cause of the first exception, because they can quote a value.
			throw new MappingException("The stored run record " + stored.id()
					+ " is damaged: it lacks a value, or a value has no meaning (" + failure.getClass().getSimpleName()
					+ ").");
		}
	}

	private RunView calculatedViewOf(RunDocument stored, @Nullable WaitReason reason) {
		RunState state = calculatedStateOf(stored);
		if (state != storedStateOf(stored)) {
			if (!hadItsTurn(stored)) {
				return viewOfATooLate(stored, reason);
			}
			return viewOfACutOff(stored, state,
					state == RunState.STOPPED ? List.of() : List.of(ProcessEnded.DOWNTIME_TOO_LONG));
		}
		return state.isEnd()
				? viewOf(stored, state, null, stored.endedAt(), nodesOf(stored.nodes()),
						stored.errors().stream().map(StoredError::toError).toList())
				: viewOf(stored, state, reason, null, nodesOf(stored.nodes()), List.of());
	}

	/** Another state than the stored one is an end that only the time gives. */
	private RunState calculatedStateOf(RunDocument stored) {
		RunState state = storedStateOf(stored);
		if (state.isEnd()) {
			return state;
		}
		Instant now = clock.instant();
		if (!hadItsTurn(stored)) {
			return now.isBefore(stored.startBefore()) ? state : RunState.FAILED;
		}
		// The stop comes first, because a run with a stop is stopped since the first minutes of its downtime.
		if (SignOfLife.isStopped(stored, now)) {
			return RunState.STOPPED;
		}
		return SignOfLife.isDowntimeOver(stored, now) ? RunState.FAILED : state;
	}

	private static RunState storedStateOf(RunDocument stored) {
		return RunState.of(stored.state())
			.orElseThrow(() -> new IllegalStateException("A stored run record has an unknown state."));
	}

	private static boolean hadItsTurn(RunDocument stored) {
		return stored.turnAt() != null || RunState.RUNNING.text().equals(stored.state());
	}

	private RunView viewOfATooLate(RunDocument stored, @Nullable WaitReason reason) {
		return viewOf(stored, RunState.FAILED, null, stored.startBefore(), nodesOf(stored.nodes()),
				List.of(startTooLate(stored.startBefore(), reason)));
	}

	private RunError startTooLate(Instant latestStartTime, @Nullable WaitReason reason) {
		if (reason == null || clock.instant().isAfter(latestStartTime.plus(LONGEST_TIME_WITH_A_REASON))) {
			return START_TOO_LATE;
		}
		return new RunError(START_TOO_LATE.code(),
				START_TOO_LATE.message() + " The reason of the wait: " + reason.code() + ".");
	}

	/**
	 * The view of a run that ended with its process. The end is the last sign of life and not the time of the read, so
	 * each later read gives the same run record.
	 */
	private static RunView viewOfACutOff(RunDocument stored, RunState state, List<RunError> ofTheRun) {
		Instant endedAt = SignOfLife.lastOf(stored);
		Map<String, RunNode> nodes = nodesOf(stored.nodes());
		List<RunError> errors = ProcessEnded.withEachOpenNode(ofTheRun, nodes, List.of());
		if (nodes != null) {
			nodes.replaceAll((_, node) -> node.afterTheRun(endedAt));
		}
		return viewOf(stored, state, null, endedAt, nodes, errors);
	}

	private static RunView viewOf(RunDocument stored, RunState state, @Nullable WaitReason waitReason, Instant endedAt,
			Map<String, RunNode> nodes, List<RunError> errors) {
		return new RunView(stored.id(),
				new WorkflowOfRun(stored.workflowKey(), stored.workflowName(), stored.workflowRevision()),
				stored.toStartedBy(), stored.requestedAt(), stored.startBefore(), state, waitReason, stored.startedAt(),
				endedAt, stored.stop() == null ? null : stored.stop().toStop(),
				stored.restarts() == null ? 0 : stored.restarts(), nodes, errors);
	}

	private static Map<String, RunNode> nodesOf(Map<String, StoredNode> stored) {
		if (stored == null) {
			return null;
		}
		Map<String, RunNode> nodes = new LinkedHashMap<>();
		stored.forEach((alias, node) -> nodes.put(alias, node.toNode()));
		return nodes;
	}

}
