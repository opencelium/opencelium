package io.opencelium.core.monitoring;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunDocument.StoredError;
import io.opencelium.core.monitoring.RunDocument.StoredNode;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;

/**
 * The run records of the current tenant: the write at a start and at a stop, the read, and the state of a run.
 * <p>
 * A run that waits is failed from its latest start time on. This time is no limit for a run that started. No task changes
 * the run record at that time. This service calculates the state from the clock each time that it gives a run record, so
 * the state is exact, and a restart of core during the wait does not change it. The database keeps the state
 * {@code waiting}, so a query for waiting runs needs the latest start time as a condition too.
 * <p>
 * The process of a started run writes a sign of life into the run record. When the last sign is too old, the process is
 * lost: the run is failed since that time, and with it each node that was open. This service calculates that state too, and
 * the database keeps the state {@code running}. {@link SignOfLife} has the rule.
 * <p>
 * A run that ended has its end state in the database, with its end and its errors. This is also a run that failed at its
 * start, or whose job message or workflow the engine refused. The clock does not change it, and core does not start it
 * again.
 * <p>
 * A stop changes no state here. The run record keeps the sender and the time of the stop, and the engine reports the end
 * of the run later. That end can be the usual one, when the stop came too late to prevent something.
 */
@Service
public class RunService {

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

	private final RunRepository runs;

	private final OpenRuns openRuns;

	private final WorkflowLookup workflows;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	RunService(RunRepository runs, OpenRuns openRuns, WorkflowLookup workflows, CurrentTenant currentTenant,
			Clock clock) {
		this.runs = runs;
		this.openRuns = openRuns;
		this.workflows = workflows;
		this.currentTenant = currentTenant;
		this.clock = clock;
	}

	/**
	 * Makes the run ID of a new run, for a caller that needs it before the run has a run record: the job message of a run
	 * and a log line of its start hold it too.
	 *
	 * @return a random run ID that no other run has
	 */
	public String newRunId() {
		byte[] bytes = new byte[ID_BYTES];
		RANDOM.nextBytes(bytes);
		return ID_FORM.formatHex(bytes);
	}

	/**
	 * Keeps the run record of a new run that waits for its start. The caller examined the access of the sender. The run
	 * record holds the 2 times in milliseconds, the precision of the database, so a later read gives the same times as this
	 * result. The caller gives the run to an engine only after this call, because a report of the engine needs the tenant
	 * of the run.
	 *
	 * @param run         a run ID of {@link #newRunId}, which no run record has yet
	 * @param workflow    the version of the workflow that the run uses
	 * @param startedBy   who starts the run
	 * @param requestedAt the time of the request
	 * @param startBefore the latest start time, after the time of the request
	 * @return the new run record
	 */
	public RunView keepWaiting(String run, WorkflowRevision workflow, StartedBy startedBy, Instant requestedAt,
			Instant startBefore) {
		RunView waiting = keep(run, workflow, startedBy, requestedAt, startBefore, RunState.WAITING, null, List.of());
		openRuns.add(run, currentTenant.get(), waiting.startBefore());
		return waiting;
	}

	/**
	 * Keeps the run record of a run that failed before it could wait for its start, so that the run record shows the
	 * result of each start. The run never ran, so its end is the time of the request. The caller examined the access of
	 * the sender. The run record holds the times in milliseconds, as for {@link #keepWaiting}.
	 *
	 * @param run         a run ID of {@link #newRunId}, which no run record has yet
	 * @param workflow    the version of the workflow of the start
	 * @param startedBy   who started the run
	 * @param requestedAt the time of the request
	 * @param startBefore the latest start time that the run would have
	 * @param errors      the reasons, at least 1
	 * @return the failed run record
	 * @throws IllegalArgumentException when there is no reason
	 */
	public RunView keepFailed(String run, WorkflowRevision workflow, StartedBy startedBy, Instant requestedAt,
			Instant startBefore, List<RunError> errors) {
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("A failed run has at least 1 error.");
		}
		return keep(run, workflow, startedBy, requestedAt, startBefore, RunState.FAILED,
				requestedAt.truncatedTo(ChronoUnit.MILLIS), errors);
	}

	/**
	 * Gives a waiting run its turn. A run gets 1 turn, from 1 core instance. The turn is the first sign of life of this
	 * process in the run record.
	 *
	 * @param run the run ID
	 * @return the run; nothing when the run cannot get a turn: it had one, it ended before its turn, also at its latest start
	 *         time, or no run record of the current tenant has the run ID
	 */
	public Optional<RunAtItsTurn> giveTurn(String run) {
		throw new UnsupportedOperationException("giveTurn");
	}

	/**
	 * Keeps the version of the workflow that a run uses: core reads the workflow at the turn of the run.
	 *
	 * @param run      the run ID of a run that got its turn
	 * @param workflow the version of the workflow with its name
	 */
	public void keepWorkflow(String run, WorkflowRevision workflow) {
		throw new UnsupportedOperationException("keepWorkflow");
	}

	/**
	 * Keeps the end of a run that failed at its turn, before an engine got it.
	 *
	 * @param run    the run ID of a run that got its turn
	 * @param errors the reasons, at least 1
	 */
	public void failAtTheTurn(String run, List<RunError> errors) {
		throw new UnsupportedOperationException("failAtTheTurn");
	}

	private RunView keep(String id, WorkflowRevision workflow, StartedBy startedBy, Instant requestedAt,
			Instant startBefore, RunState state, Instant endedAt, List<RunError> errors) {
		RunDocument run = new RunDocument(id, currentTenant.get().value(), workflow.key(), workflow.name(),
				workflow.revision(), startedBy.kind(), startedBy.username(), state.text(),
				requestedAt.truncatedTo(ChronoUnit.MILLIS), startBefore.truncatedTo(ChronoUnit.MILLIS), null, null, endedAt,
				null, null, errors.stream().map(StoredError::of).toList());
		runs.insert(run);
		return viewOf(run);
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
	 * @throws IllegalStateException when the stored state of the run or a stored ACL entry of the workflow is unreadable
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
	 * Keeps the stop of a run that did not end, at this moment. The first stop stays: a later one changes nothing and gives
	 * the run record with the first one. The caller examined the access of the sender with {@link #canStop}. The caller
	 * gives the stop to the engine only after this call, so that the run record of each stopped run names the sender.
	 *
	 * @param run      the run ID
	 * @param username the current username of the OpenCelium user who stops the run
	 * @return the run record with the first stop. A run that ended directly after the write has its end state in it. Nothing
	 *         when the run ended before the stop, also at its latest start time or because its process is lost, and the run
	 *         record is as it was.
	 * @throws org.springframework.data.mapping.MappingException when the stored run record is damaged
	 * @throws IllegalStateException                             when a stored value of the run record is unreadable
	 */
	public Optional<RunView> keepStop(String run, String username) {
		StopRequest stop = new StopRequest(username, clock.instant().truncatedTo(ChronoUnit.MILLIS));
		Optional<RunView> stopped = tryToKeepStop(run, stop);
		if (stopped.isPresent() && stopped.get().stop() == null) {
			// The late write of the start of the run came between the refused stop and the read. The run cannot wait again, so
			// the second try finds an open run or its end.
			stopped = tryToKeepStop(run, stop);
		}
		return stopped;
	}

	/** @return the run record after the try, without a stop when the run started during it; nothing for a run that ended */
	private Optional<RunView> tryToKeepStop(String run, StopRequest stop) {
		boolean kept = runs.keepStop(run, stop);
		return runs.findById(run).map(this::viewOf).filter(current -> kept || !current.state().isEnd());
	}

	/**
	 * The only place that calculates the state of a run. A run that ended keeps its stored state, and so does a started run
	 * whose process writes signs of life. A run that waits is failed at the latest start time itself and after it.
	 */
	private RunView viewOf(RunDocument stored) {
		RunState state = RunState.of(stored.state())
			.orElseThrow(() -> new IllegalStateException("A stored run record has an unknown state."));
		return switch (state) {
			case RUNNING -> SignOfLife.isLost(stored, clock.instant()) ? viewOfALost(stored)
					: viewOf(stored, state, null, nodesOf(stored.nodes()), List.of());
			case COMPLETED, FAILED, STOPPED -> viewOf(stored, state, stored.endedAt(), nodesOf(stored.nodes()),
					stored.errors().stream().map(StoredError::toError).toList());
			case WAITING -> clock.instant().isBefore(stored.startBefore())
					? viewOf(stored, RunState.WAITING, null, nodesOf(stored.nodes()), List.of())
					: viewOf(stored, RunState.FAILED, stored.startBefore(), nodesOf(stored.nodes()),
							List.of(START_TOO_LATE));
		};
	}

	/** The end is the last sign of life and not the time of the read, so each later read gives the same run record. */
	private static RunView viewOfALost(RunDocument stored) {
		Instant endedAt = SignOfLife.lastOf(stored);
		Map<String, RunNode> nodes = nodesOf(stored.nodes());
		List<RunError> errors = ProcessEnded.withEachOpenNode(List.of(ProcessEnded.OF_THE_FULL_RUN), nodes);
		if (nodes != null) {
			nodes.replaceAll((_, node) -> node.afterTheRun(endedAt));
		}
		return viewOf(stored, RunState.FAILED, endedAt, nodes, errors);
	}

	private static RunView viewOf(RunDocument stored, RunState state, Instant endedAt, Map<String, RunNode> nodes,
			List<RunError> errors) {
		return new RunView(stored.id(),
				new WorkflowRevision(stored.workflowKey(), stored.workflowName(), stored.workflowRevision()),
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
