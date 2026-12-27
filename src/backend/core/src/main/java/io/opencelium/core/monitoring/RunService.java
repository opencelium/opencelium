package io.opencelium.core.monitoring;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mapping.MappingException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunDocument.StoredError;
import io.opencelium.core.monitoring.RunDocument.StoredNode;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;

/**
 * The run records of the current tenant: the write at a start, at a turn and at a stop, the read, the search for the next
 * waiting run, the number of the waiting runs, and the state of a run.
 * <p>
 * A new run waits for its turn. A run without a turn is failed from its latest start time on. No task changes the run
 * record at that time. This service calculates the state from the clock each time that it gives a run record, so the state
 * is exact, and a restart of core during the wait does not change it. The database keeps the state {@code waiting} for some
 * time, so a query for runs without a turn needs the latest start time as a condition too.
 * <p>
 * From the turn of a run on, the engine compares the latest start time and reports the end of a run that comes too late. So
 * outside the engine, only 1 rule ends such a run, also while it still waits for the engine: its process writes a sign of
 * life into the run record. When the last sign is too old, the process is lost, and the run is failed since that time, and
 * with it each node that was open. This service calculates that state too, and the database keeps the earlier state for some
 * time. {@link SignOfLife} has the rule.
 * <p>
 * The 2 calculated ends come into the database with {@link #findWorkflowsWithAnOpenRun} and, for 1 workflow, with
 * {@link #hasWaitingOrOpenRun}, because a run without a stored end would hold the next run of its workflow. The write has the
 * result of the read, so no reader sees a difference. Only a run whose run record is damaged gets no end. It holds the runs
 * of its own workflow and its place of the tenant, and no other run.
 * <p>
 * A run can reserve its workflow, from its start on or from its turn on. A unique index of the database permits only 1 run
 * with the reservation of a workflow, so 2 core instances cannot keep or open 2 such runs. The write of the start or of the
 * turn is also the one of the reservation, and each write of an end removes it. So no reservation stays without its run after
 * a crash between 2 writes.
 * <p>
 * The same applies to the limit for the open runs of a tenant. Each turn with this limit reserves 1 numbered place of the
 * tenant, and a second unique index permits only 1 run with the same number. A count before the write alone would not be
 * exact, because 2 core instances can count at the same moment.
 * <p>
 * A run that ended has its end state in the database, with its end and its errors. This is also a run that failed at its
 * turn, or whose job message or workflow the engine refused. The clock does not change it, and core does not start it
 * again.
 * <p>
 * No engine has a run without a turn, so a stop ends it here. After the turn, a stop changes no state here: the run record
 * keeps the sender and the time of the stop, and the engine reports the end of the run later. That end can be the usual
 * one, when the stop came too late to prevent something.
 */
@Service
public class RunService {

	private static final Log log = LogFactory.getLog(RunService.class);

	/** The number of random bytes of a run ID: 128 bits. */
	private static final int ID_BYTES = 16;

	/**
	 * The source of the run IDs. A run ID gives no access, but the next one must not be guessable from the last one, so
	 * that a run ID shows nothing about another run.
	 */
	private static final SecureRandom RANDOM = new SecureRandom();

	/** Digits and lower-case letters only, so a run ID is also a safe name of a folder on each file system. */
	private static final HexFormat ID_FORM = HexFormat.of();

	private static final RunError START_TOO_LATE = new RunError("start-too-late",
			"The run did not start before its latest start time.");

	/** The most tries of 1 turn. Each further try needs another run that got its turn since the last one. */
	private static final int MOST_TRIES = 10;

	private final RunRepository runs;

	private final OpenRuns openRuns;

	private final WorkflowLookup workflows;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	/** The run ID of each damaged run record without its end, so the log has 1 line for each of them. */
	private final Set<String> damaged = ConcurrentHashMap.newKeySet();

	RunService(RunRepository runs, OpenRuns openRuns, WorkflowLookup workflows, CurrentTenant currentTenant,
			Clock clock) {
		this.runs = runs;
		this.openRuns = openRuns;
		this.workflows = workflows;
		this.currentTenant = currentTenant;
		this.clock = clock;
	}

	/**
	 * Keeps the run record of a new run that waits for its turn. The caller examined the access of the sender. The run
	 * record holds the 2 times in milliseconds, the precision of the database, so a later read gives the same times as this
	 * result.
	 *
	 * @param workflowKey  the workflow key; core reads the version that the run uses only at the turn
	 * @param workflowName the workflow name at the start
	 * @param senderId     the user ID of the OpenCelium user who starts the run, for the checks at the turn
	 * @param startedBy    who starts the run
	 * @param requestedAt  the time of the request
	 * @param startBefore  the latest start time, after the time of the request
	 * @param reserve      {@code true} when the run reserves its workflow until its end. The database then keeps only 1 of 2
	 *                     such runs, also when 2 core instances write them at the same time. A run without a reservation does
	 *                     not stop this write: the caller finds it with {@link #hasWaitingOrOpenRun}.
	 * @return the new run record, with a random run ID that no other run has; nothing when another run has the reservation,
	 *         and core keeps no run record then
	 */
	public Optional<RunView> keepWaiting(String workflowKey, String workflowName, String senderId, StartedBy startedBy,
			Instant requestedAt, Instant startBefore, boolean reserve) {
		RunDocument run = new RunDocument(newRunId(), currentTenant.get().value(), workflowKey, workflowName, null,
				startedBy.kind(), startedBy.username(), Objects.requireNonNull(senderId, "senderId"),
				RunState.WAITING.text(), requestedAt.truncatedTo(ChronoUnit.MILLIS),
				startBefore.truncatedTo(ChronoUnit.MILLIS), null, reserve ? workflowKey : null, null, null, null, null,
				null, null, List.of());
		return runs.insert(run) ? Optional.of(viewOf(run)) : Optional.empty();
	}

	private static String newRunId() {
		byte[] bytes = new byte[ID_BYTES];
		RANDOM.nextBytes(bytes);
		return ID_FORM.formatHex(bytes);
	}

	/**
	 * Finds the run that waits longest for its turn, of all runs that still can get one. A run that had its turn, that ended
	 * or that came to its latest start time is not one of them. The run records are in the database, so a restart of core
	 * does not change the sequence, and each core instance has the same one. Only a run with the reservation of its workflow
	 * comes before the older runs of the same workflow, because the database refuses their reservation until its end.
	 *
	 * @param without          the run IDs of the runs that the caller gives a turn at this moment, whose run records possibly
	 *                         do not show it yet
	 * @param withoutWorkflows the workflow keys of the workflows whose runs must wait longer. Such a run does not stop the
	 *                         later runs of the other workflows.
	 * @return the run for {@link #giveTurn} or {@link #giveTurnWithReservations}, which can still refuse the turn, for example
	 *         because another core instance was faster; nothing when no other run of the current tenant waits
	 */
	public Optional<WaitingRun> findNextWaiting(Set<String> without, Set<String> withoutWorkflows) {
		return runs.findOldestWaiting(now(), without, withoutWorkflows);
	}

	/**
	 * Finds the workflows with an open run, of all core instances. A run is open from its turn to its end, whether or not it
	 * reserved its workflow. A run that reserved its workflow at its start and still waits for its turn is not open.
	 * <p>
	 * First, this call writes each end that only the time gives until now: of the runs whose process is lost, and of the runs
	 * without a turn at their latest start time. So such a run holds no other run any more. A damaged run record gets no end,
	 * so its workflow keeps an open run, and the application log names the run 1 time. The runs of the other workflows go
	 * on.
	 *
	 * @return the workflow keys
	 * @throws org.springframework.dao.DataAccessException when the database does not answer: the result would be incomplete
	 */
	public Set<String> findWorkflowsWithAnOpenRun() {
		runs.findWithACalculatedEnd(now()).forEach(this::keepCalculatedEnd);
		return runs.findWorkflowsWithAnOpenRun(now());
	}

	/**
	 * Tells if a run of the workflow waits for its turn or is open, in any core instance, whether or not it reserved its
	 * workflow.
	 * <p>
	 * First, this call writes the ends that only the time gives until now, as {@link #findWorkflowsWithAnOpenRun} does, but
	 * only of the runs of this workflow. So a run that came to its latest start time without a turn does not count, and a run
	 * whose process is lost does not count either. A damaged run record gets no end, so its run counts.
	 *
	 * @param workflowKey the workflow key
	 * @throws org.springframework.dao.DataAccessException when the database does not answer
	 */
	public boolean hasWaitingOrOpenRun(String workflowKey) {
		runs.findWithACalculatedEndOf(workflowKey, now()).forEach(this::keepCalculatedEnd);
		return runs.hasRunWithoutAnEnd(workflowKey);
	}

	private void keepCalculatedEnd(String run) {
		try {
			runs.findById(run).ifPresent(stored -> {
				RunView calculated = viewOf(stored);
				// A sign of life can come after the search.
				if (calculated.state().isEnd()) {
					runs.keepCalculatedEnd(stored, calculated);
				}
			});
		}
		catch (MappingException _) {
			if (damaged.add(run)) {
				log.error("The run record of the run " + run + " is damaged, so core cannot write its end. The run can hold the"
						+ " next run or each start of its workflow, and also a place of its tenant.");
			}
		}
	}

	/**
	 * Counts the runs of the current tenant that wait for their turn, of all core instances. The runs are the ones that
	 * {@link #findNextWaiting} can give. So a run that had its turn, that ended or that came to its latest start time does not
	 * count.
	 *
	 * @param most the largest number that the caller needs, 1 or more. The count stops there, so it stays short when very many
	 *             runs wait.
	 * @return the number of these runs, or {@code most} when more of them wait
	 */
	public long countWaiting(int most) {
		return runs.countWaiting(now(), most);
	}

	/**
	 * Counts the runs of 1 workflow that wait for their turn, as {@link #countWaiting} does for all workflows of the current
	 * tenant.
	 *
	 * @param workflowKey the workflow key
	 * @param most        the largest number that the caller needs, 1 or more
	 * @return the number of these runs, or {@code most} when more of them wait
	 */
	public long countWaitingOf(String workflowKey, int most) {
		return runs.countWaitingOf(workflowKey, now(), most);
	}

	/**
	 * Gives a waiting run its turn. A run gets 1 turn, from 1 core instance. The turn is the first sign of life of this
	 * process in the run record, and from now on, the watch of the open runs keeps the signs of life up to date. The caller
	 * then gives the run to an engine, which reports its end, or ends it with {@link #failAtTheTurn}.
	 *
	 * @param run the run ID
	 * @return the run; nothing when the run cannot get a turn: it had one, it ended before its turn, also at its latest start
	 *         time, or no run record of the current tenant has the run ID
	 */
	public Optional<RunAtItsTurn> giveTurn(String run) {
		return open(runs.giveTurn(run, now()));
	}

	/**
	 * Tells if the current tenant can have 1 more open run with a place, in all core instances together. The caller calls
	 * {@link #findWorkflowsWithAnOpenRun} before, so that no run of a lost process holds a place.
	 *
	 * @param mostOpenRuns the most open runs of the tenant, 1 or more
	 * @param inTheirTurn  the run IDs of the runs of the tenant that the caller gives a turn at this moment. Each of them uses
	 *                     1 place, whether or not the database shows its turn yet.
	 */
	public boolean hasAFreePlace(int mostOpenRuns, Set<String> inTheirTurn) {
		return inTheirTurn.size() + runs.countReservedPlaces(inTheirTurn, mostOpenRuns) < mostOpenRuns;
	}

	/**
	 * Gives a waiting run its turn as {@link #giveTurn} does, and reserves its workflow, a place of its tenant, or both until
	 * the end of the run. While another run has the reservation of the workflow, or while the tenant has no free place, the run
	 * gets no turn and waits as before. The database decides this, so of 2 calls at the same time for the same reservation,
	 * also in 2 core instances, only 1 opens its run.
	 * <p>
	 * When another run took the place in the meantime, the call tries the next free one. So the run does not wait while its
	 * tenant has a place for it.
	 * <p>
	 * A run without a reservation does not stop this turn. The caller finds the workflow of such a run with
	 * {@link #findWorkflowsWithAnOpenRun}.
	 *
	 * @param ofTheWorkflow {@code true} when the run reserves its workflow
	 * @param mostOpenRuns  the most open runs of the tenant, 1 or more; empty for a run that needs no place of the tenant
	 * @return the run at its turn, or the reason why it has none
	 * @throws DuplicateKeyException when the database refuses each try and no other run explains this, for example because of
	 *                               a damaged run record; the run waits as before
	 */
	public TurnDecision giveTurnWithReservations(WaitingRun run, boolean ofTheWorkflow, OptionalInt mostOpenRuns) {
		for (int tries = 1;; tries++) {
			OptionalInt place = OptionalInt.empty();
			if (mostOpenRuns.isPresent()) {
				place = findFreePlace(mostOpenRuns.getAsInt());
				if (place.isEmpty()) {
					return new TurnDecision.TenantAtItsLimit();
				}
			}
			try {
				return TurnDecision.of(open(runs.giveTurnWithReservations(run, ofTheWorkflow, place, now())));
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
	 * Finds the lowest free number. An admin can make the limit lower while more runs are open, so a run can have a number
	 * above the limit. Such a run also uses 1 of the places, so the count of all of them decides first. And because each core
	 * instance takes the lowest number, 2 instances with 1 last place want the same number, and the database refuses 1 of
	 * them.
	 */
	private OptionalInt findFreePlace(int mostOpenRuns) {
		Set<Integer> reserved = runs.findReservedPlaces();
		return reserved.size() >= mostOpenRuns ? OptionalInt.empty()
				: IntStream.rangeClosed(1, mostOpenRuns).filter(number -> !reserved.contains(number)).findFirst();
	}

	private Optional<RunAtItsTurn> open(Optional<RunDocument> stored) {
		// A damaged run record fails here. No engine gets its run, so the run must not get signs of life for all time.
		Optional<RunAtItsTurn> run = stored.map(RunService::atItsTurn);
		run.ifPresent(open -> openRuns.add(open.run(), currentTenant.get()));
		return run;
	}

	private static RunAtItsTurn atItsTurn(RunDocument stored) {
		return new RunAtItsTurn(stored.id(), stored.workflowKey(), stored.senderId(),
				new StartedBy(stored.startedByKind(), stored.startedByUsername()), stored.startBefore());
	}

	/**
	 * Keeps the version of the workflow that a run uses: core reads the workflow at the turn of the run.
	 *
	 * @param run      the run ID of a run that got its turn
	 * @param workflow the version of the workflow with its name
	 * @throws IllegalStateException when the run does not wait any more, for example because its process slept for some
	 *                               minutes, so that a read shows the run as failed; the run must not start then
	 */
	public void keepWorkflow(String run, WorkflowRevision workflow) {
		if (!runs.keepWorkflow(run, workflow)) {
			throw new IllegalStateException("The run ended during its turn.");
		}
	}

	/**
	 * Keeps the end of a run that failed at its turn, before an engine got it. The run is no open run of this process any
	 * more, also when the write fails: it gets no more signs of life then, so a read shows it as failed some minutes later. A
	 * run that ended in the meantime keeps its end.
	 *
	 * @param run    the run ID of a run that got its turn
	 * @param errors the reasons, at least 1
	 * @throws IllegalArgumentException when there is no reason
	 */
	public void failAtTheTurn(String run, List<RunError> errors) {
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("A failed run has at least 1 error.");
		}
		openRuns.remove(run);
		runs.failWaiting(run, now(), errors);
	}

	/** @return the time in the precision of the database */
	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MILLIS);
	}

	/**
	 * Reads 1 run record for an OpenCelium user with the access level {@link AccessLevel#VIEW} or a higher one on the
	 * workflow of the run. The start of a run gives no access to its run record.
	 *
	 * @param reader the OpenCelium user who reads
	 * @param run    the run ID
	 * @return the run record with the state of this moment; nothing when no run record of the current tenant has the run
	 *         ID, when the reader has no access to the workflow and when the workflow does not exist any more, so that the
	 *         caller cannot tell the 3 cases apart
	 * @throws org.springframework.data.mapping.MappingException when the stored run record is damaged
	 * @throws IllegalStateException                             when a stored ACL entry of the workflow is unreadable
	 */
	Optional<RunView> read(UserPrincipal reader, String run) {
		return runs.findById(run)
			.filter(stored -> workflows.findForRead(reader, stored.workflowKey()).isPresent())
			.map(this::viewOf);
	}

	/**
	 * Examines the access of an OpenCelium user who stops a run. The sender needs the access level
	 * {@link AccessLevel#EXECUTE} or a higher one on the workflow of the run. The rules for the sender are the ones of a
	 * start.
	 *
	 * @param sender the OpenCelium user who stops the run
	 * @param run    the run ID
	 * @return {@code true} also for a run that ended; {@code false} in the 3 cases in which a read gives nothing, so that
	 *         the caller cannot tell them apart
	 * @throws org.springframework.security.access.AccessDeniedException as {@link WorkflowLookup#findForStop} says
	 * @throws org.springframework.security.core.AuthenticationException as {@link WorkflowLookup#findForStop} says
	 * @throws org.springframework.data.mapping.MappingException         when the stored run record is damaged
	 * @throws IllegalStateException                                     when a stored ACL entry of the workflow is
	 *                                                                   unreadable
	 */
	public boolean canStop(UserPrincipal sender, String run) {
		return runs.findById(run)
			.filter(stored -> workflows.findForStop(sender, stored.workflowKey()).isPresent())
			.isPresent();
	}

	/**
	 * Keeps the stop of a run that did not end, at this moment. A run without a turn is stopped with this write. After the
	 * turn, the first stop stays: a later one changes nothing and gives the run record with the first one. The caller
	 * examined the access of the sender with {@link #canStop}. The caller gives the stop to the engine only after this call,
	 * so that the run record of each stopped run names the sender.
	 *
	 * @param run      the run ID
	 * @param username the current username of the OpenCelium user who stops the run
	 * @return the run record with the first stop. A run without a turn, and a run that ended directly after the write, has its
	 *         end state in it. Nothing when the run ended before the stop, also at its latest start time or because its
	 *         process is lost, and the run record is as it was.
	 * @throws org.springframework.data.mapping.MappingException when the stored run record is damaged
	 */
	public Optional<RunView> keepStop(String run, String username) {
		StopRequest stop = new StopRequest(username, now());
		if (runs.stopBeforeTheTurn(run, stop)) {
			return runs.findById(run).map(this::viewOf);
		}
		// The run cannot lose its turn again, so no later stop needs the first write.
		Optional<RunView> stopped = tryToKeepStop(run, stop);
		if (stopped.isPresent() && stopped.get().stop() == null) {
			// A core instance whose clock is behind gave the run its turn between the refused stop and the read. A run gets only
			// 1 turn, so the second try finds an open run or its end.
			stopped = tryToKeepStop(run, stop);
		}
		return stopped;
	}

	/** @return the run record after the try, without a stop when the run got its turn during it; nothing for a run that ended */
	private Optional<RunView> tryToKeepStop(String run, StopRequest stop) {
		boolean kept = runs.keepStop(run, stop);
		return runs.findById(run).map(this::viewOf).filter(current -> kept || !current.state().isEnd());
	}

	/**
	 * Makes the run record with the state of this moment. Nothing but the values of the stored run record can stop this
	 * step, so each exception of it means a damaged run record.
	 *
	 * @throws MappingException when a value is missing or has no meaning; it has no text and no cause of the first
	 *                          exception, because they can quote a value
	 */
	private RunView viewOf(RunDocument stored) {
		try {
			return calculatedViewOf(stored);
		}
		catch (RuntimeException failure) {
			throw new MappingException("A stored run record is damaged: it lacks a value, or a value has no meaning ("
					+ failure.getClass().getSimpleName() + ").");
		}
	}

	/**
	 * The only place that calculates the state of a run. A run that ended keeps its stored state, and so does a run after its
	 * turn whose process writes signs of life. A run without a turn is failed at the latest start time itself and after it.
	 */
	private RunView calculatedViewOf(RunDocument stored) {
		RunState state = RunState.of(stored.state())
			.orElseThrow(() -> new IllegalStateException("A stored run record has an unknown state."));
		return switch (state) {
			case WAITING -> stored.turnAt() == null ? viewWithoutATurn(stored) : viewAfterTheTurn(stored, state);
			case RUNNING -> viewAfterTheTurn(stored, state);
			case COMPLETED, FAILED, STOPPED -> viewOf(stored, state, stored.endedAt(), nodesOf(stored.nodes()),
					stored.errors().stream().map(StoredError::toError).toList());
		};
	}

	private RunView viewWithoutATurn(RunDocument stored) {
		return clock.instant().isBefore(stored.startBefore())
				? viewOf(stored, RunState.WAITING, null, nodesOf(stored.nodes()), List.of())
				: viewOf(stored, RunState.FAILED, stored.startBefore(), nodesOf(stored.nodes()), List.of(START_TOO_LATE));
	}

	private RunView viewAfterTheTurn(RunDocument stored, RunState state) {
		return SignOfLife.isLost(stored, clock.instant()) ? viewOfALost(stored)
				: viewOf(stored, state, null, nodesOf(stored.nodes()), List.of());
	}

	/** The end is the last sign of life and not the time of the read, so each later read gives the same run record. */
	private static RunView viewOfALost(RunDocument stored) {
		Instant endedAt = SignOfLife.lastOf(stored);
		Map<String, RunNode> nodes = nodesOf(stored.nodes());
		List<RunError> errors = ProcessEnded.withEachOpenNode(List.of(ProcessEnded.OF_THE_FULL_RUN), nodes, Set.of());
		if (nodes != null) {
			nodes.replaceAll((_, node) -> node.afterTheRun(endedAt));
		}
		return viewOf(stored, RunState.FAILED, endedAt, nodes, errors);
	}

	private static RunView viewOf(RunDocument stored, RunState state, Instant endedAt, Map<String, RunNode> nodes,
			List<RunError> errors) {
		return new RunView(stored.id(),
				new WorkflowOfRun(stored.workflowKey(), stored.workflowName(), stored.workflowRevision()),
				new StartedBy(stored.startedByKind(), stored.startedByUsername()), stored.requestedAt(),
				stored.startBefore(), state, stored.startedAt(), endedAt,
				stored.stop() == null ? null : stored.stop().toStop(), nodes, errors);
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
