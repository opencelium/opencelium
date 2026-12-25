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
 * The run records of the current tenant: the write at a start, the read, and the state of a run.
 * <p>
 * A run that waits is failed from its latest start time on. No task changes the run record at that time. This service
 * calculates the state from the clock each time that it gives a run record, so the state is exact, and a restart of core
 * during the wait does not change it. The database keeps the state {@code waiting}, so a query for waiting runs needs the
 * latest start time as a condition too.
 * <p>
 * A run that failed at its start, or whose job message or workflow the engine refused, has the state {@code failed} in the
 * database, with its end and its errors. The clock does not change it, and core does not start it again.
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

	private RunView keep(String id, WorkflowRevision workflow, StartedBy startedBy, Instant requestedAt,
			Instant startBefore, RunState state, Instant endedAt, List<RunError> errors) {
		RunDocument run = new RunDocument(id, currentTenant.get().value(), workflow.key(), workflow.name(),
				workflow.revision(), startedBy.kind(), startedBy.username(), state.text(),
				requestedAt.truncatedTo(ChronoUnit.MILLIS), startBefore.truncatedTo(ChronoUnit.MILLIS), null, endedAt, null,
				errors.stream().map(StoredError::of).toList());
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
	 * The only place that calculates the state of a run. A stored failure stays as it is. A run that waits is failed at
	 * the latest start time itself and after it.
	 */
	private RunView viewOf(RunDocument stored) {
		RunState state = RunState.of(stored.state())
			.orElseThrow(() -> new IllegalStateException("A stored run record has an unknown state."));
		return switch (state) {
			case FAILED -> viewOf(stored, RunState.FAILED, stored.endedAt(),
					stored.errors().stream().map(StoredError::toError).toList());
			case WAITING -> clock.instant().isBefore(stored.startBefore())
					? viewOf(stored, RunState.WAITING, null, List.of())
					: viewOf(stored, RunState.FAILED, stored.startBefore(), List.of(START_TOO_LATE));
		};
	}

	private static RunView viewOf(RunDocument stored, RunState state, Instant endedAt, List<RunError> errors) {
		return new RunView(stored.id(),
				new WorkflowRevision(stored.workflowKey(), stored.workflowName(), stored.workflowRevision()),
				new StartedBy(stored.startedByKind(), stored.startedByUsername()), stored.requestedAt(),
				stored.startBefore(), state, stored.startedAt(), endedAt, statesOf(stored.nodes()), errors);
	}

	private static Map<String, NodeState> statesOf(Map<String, StoredNode> nodes) {
		if (nodes == null) {
			return null;
		}
		Map<String, NodeState> states = new LinkedHashMap<>();
		nodes.forEach((alias, node) -> states.put(alias, NodeState.of(node.state())
			.orElseThrow(() -> new IllegalStateException("A stored run record has a node with an unknown state."))));
		return states;
	}

}
