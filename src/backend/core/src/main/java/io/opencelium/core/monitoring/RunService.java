package io.opencelium.core.monitoring;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.workflow.WorkflowRevision;
import io.opencelium.execution.engine.SavedRunAnswer;

public interface RunService {

	String newRunId();

	/**
	 * The caller must examine the access of the sender first. With {@code reserve}, the database keeps only 1 of 2 such
	 * runs at the same time. A run without a reservation does not stop this write: the caller must look for it with
	 * {@link #hasWaitingOrOpenRun}. The result is also empty when {@link #hasRunOf} is true.
	 */
	Optional<RunView> keepWaiting(String newRun, String workflowKey, String workflowName,
			@Nullable String senderId, StartedBy startedBy, Instant requestedAt, Instant startBefore, boolean reserve);

	/** Also for a run that ended: a schedule gets only 1 run for each of its times. */
	boolean hasRunOf(String schedule, Instant dueAt);

	/**
	 * The caller must examine the access level on the workflow of each schedule. The result has each given schedule key,
	 * also the one of a schedule without a run.
	 */
	Map<String, RunsOfASchedule> findRunsOf(Set<String> schedules);

	/**
	 * The caller must examine the access level on the workflow of each webhook. A webhook without a run that core can read
	 * is not in the result.
	 */
	Map<String, RunOfATrigger> findLastRunsOf(Set<String> webhooks);

	Optional<WaitingRun> findNextWaiting(Set<String> without, Set<String> withoutWorkflows);

	/**
	 * Writes the ends that only the time gives. A damaged run record gets no end, so its run can still hold its workflow
	 * and its place. A saved run gets no end here while core expects it from the engine.
	 */
	void keepCalculatedEnds();

	/** First calls {@link #keepCalculatedEnds}, so that a run of a lost process holds no other run. */
	Set<String> findWorkflowsWithAnOpenRun();

	boolean hasWaitingOrOpenRun(String workflowKey);

	boolean hasAnOpenRun();

	long countWaiting(int most);

	long countWaitingOf(String workflowKey, int most);

	/**
	 * The caller must give the run to an engine or end it with {@link #failAtTheTurn}: else this process keeps the run
	 * open and writes its signs of life.
	 */
	Optional<RunAtItsTurn> giveTurn(String run, Duration longestDowntime);

	/**
	 * Call {@link #findWorkflowsWithAnOpenRun} first, so that no run of a lost process holds a place. The runs of
	 * {@code inTheirTurn} count apart, because the database possibly does not show their turn yet.
	 */
	boolean hasAFreePlace(int mostOpenRuns, Set<String> inTheirTurn);

	/**
	 * A run without a reservation does not stop this turn: the caller must find the workflow of such a run with
	 * {@link #findWorkflowsWithAnOpenRun} first. After the turn, the caller has the duty that {@link #giveTurn} names.
	 */
	TurnDecision giveTurnWithReservations(WaitingRun run, boolean ofTheWorkflow, OptionalInt mostOpenRuns,
			Duration longestDowntime);

	void keepWorkflow(String run, WorkflowRevision workflow);

	void failAtTheTurn(String run, List<RunError> errors);

	/**
	 * Call before anything can write a calculated end: core writes none for these runs of an earlier process while it
	 * expects their end from the engine, also after their longest downtime.
	 */
	void keepSavedRuns(Set<String> saved);

	/** For a saved run that core gives up: the calculated ends then apply to it as to each other run. */
	void forgetSavedRun(String run);

	/**
	 * For a saved run whose end the engine cannot give: the run record alone gives it, as for a run without saved data.
	 * After a refused write, the caller asks for the answer again.
	 */
	void endSavedRunWithoutTheEngine(String run);

	/**
	 * The answer for a run that an earlier process saved, with {@code restarts} continuations when it continues now.
	 * {@code reason} tells why it cannot continue, and it is {@code null} for a run that can. Empty when core cannot know
	 * the answer yet: the caller asks again. After an answer with work for the engine, this process keeps the run open.
	 */
	Optional<SavedRunAnswer> answerForASavedRun(String run, int restarts, Instant longestDowntimeEnd,
			@Nullable ReportedError reason);

	/**
	 * Ends each open run of an earlier process of this data directory that the engine has no data of: it never got the
	 * run, or the data is lost. {@code false} when a write was refused, so that a later call looks again.
	 */
	boolean endRunsWithoutSavedData(Set<String> saved);

	/** Examines only the access: the result is {@code true} also for a run that ended. */
	boolean canStop(UserPrincipal sender, String run);

	/**
	 * The caller must examine the access with {@link #canStop} first, and give the stop to the engine only after this
	 * call, so that the run record of each run that stops because of it names an OpenCelium user.
	 */
	Optional<RunView> keepStop(String run, String username);

}
