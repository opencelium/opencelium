package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.core.monitoring.RunDocument.StoredError;
import io.opencelium.core.monitoring.RunDocument.StoredNode;
import io.opencelium.core.monitoring.RunDocument.StoredStop;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.workflow.WorkflowRevision;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The runs collection, limited to the run records of the current tenant: each operation goes through the tenant-document
 * access, so a run record of another tenant looks like a run record that does not exist.
 */
@Repository
class RunRepository {

	private final TenantDocuments documents;

	private final Clock clock;

	/**
	 * @param clock the time of each sign of life after the turn, and the time that decides if a run is failed because its
	 *              process is lost
	 */
	RunRepository(TenantDocuments documents, Clock clock) {
		this.documents = documents;
		this.clock = clock;
	}

	void insert(RunDocument run) {
		documents.insert(run);
	}

	/**
	 * Reads the run record without an examination of the access: the caller examines the access level of the OpenCelium
	 * user on the workflow of the run.
	 *
	 * @param id the run ID
	 * @return the run record; nothing for a run ID that no run record of the current tenant has
	 * @throws org.springframework.data.mapping.MappingException when the stored run record is damaged
	 */
	Optional<RunDocument> findById(String id) {
		return documents.findOne(RunDocument.class, where(RunDocument.ID).is(id));
	}

	/**
	 * Finds the run that waits longest for its turn. The time of the request gives the sequence, and for equal times the run
	 * ID, so each core instance finds the same run. The database gives only this 1 run ID, because many runs can wait.
	 * <p>
	 * The condition is the one of {@link #giveTurn}. With a wider one, a run that never gets a turn could stay the first one,
	 * and no run after it would start.
	 *
	 * @param at      the time of the look, in milliseconds
	 * @param without the run IDs that the caller knows already; the method leaves them out
	 * @return the run ID; nothing when no other run of the current tenant can get a turn
	 */
	Optional<String> findOldestWaiting(Instant at, Set<String> without) {
		return documents
			.findFirstFields(RunDocument.class, canGetItsTurn(at).and(RunDocument.ID).nin(without),
					Sort.by(RunDocument.REQUESTED_AT, RunDocument.ID), RunDocument.ID)
			.map(found -> found.getString(RunDocument.ID));
	}

	/**
	 * Counts the runs of the current tenant that wait for their turn. The condition is the one of {@link #findOldestWaiting}:
	 * a run that never gets a turn uses no space of the run queue.
	 *
	 * @param at   the time of the count, in milliseconds
	 * @param most the number at which the database stops the count, 1 or more
	 * @return the number of these runs, or {@code most} when more of them wait
	 */
	long countWaiting(Instant at, int most) {
		return documents.countUpTo(RunDocument.class, canGetItsTurn(at), most);
	}

	/**
	 * Counts the runs of 1 workflow that wait for their turn, as {@link #countWaiting} does for all workflows.
	 *
	 * @param workflowKey the workflow key
	 */
	long countWaitingOf(String workflowKey, Instant at, int most) {
		return documents.countUpTo(RunDocument.class, canGetItsTurn(at).and(RunDocument.WORKFLOW_KEY).is(workflowKey),
				most);
	}

	/**
	 * Gives a run its turn, in 1 operation of the database. So a run gets 1 turn, also when 2 core instances try it at the
	 * same time, and a stop or the latest start time before the turn leaves none. The turn is the first sign of life of the
	 * run. It removes the user ID of the sender, which no later step needs. A waiting run record without this ID comes from a
	 * version without a turn, and it gets none.
	 *
	 * @param id the run ID
	 * @param at the time of the turn, in milliseconds
	 * @return the run record from before the turn; nothing when nothing changed, because no run of the current tenant with the
	 *         run ID waits for a turn
	 * @throws org.springframework.data.mapping.MappingException when the stored run record is damaged; the run has its turn
	 *                                                           then
	 */
	Optional<RunDocument> giveTurn(String id, Instant at) {
		return documents.findAndModify(RunDocument.class, canGetItsTurn(at).and(RunDocument.ID).is(id),
				new Update().set(RunDocument.TURN_AT, at)
					.set(RunDocument.SIGN_OF_LIFE, at)
					.unset(RunDocument.SENDER_ID));
	}

	/**
	 * Keeps the version of the workflow that a run uses, after its turn and before its start.
	 *
	 * @param id the run ID
	 * @return {@code false} when nothing changed, because no run of the current tenant with the run ID waits after its turn
	 */
	boolean keepWorkflow(String id, WorkflowRevision workflow) {
		return documents.update(RunDocument.class,
				new Criteria().andOperator(where(RunDocument.ID).is(id), openWith(RunState.WAITING)),
				new Update().set(RunDocument.WORKFLOW_NAME, workflow.name())
					.set(RunDocument.WORKFLOW_REVISION, workflow.revision())) > 0;
	}

	/**
	 * Keeps a sign of life of each run that waits after its turn. The time of the sign of life is the one of this call.
	 * Nothing changes for a run that started or ended in the meantime.
	 *
	 * @param ids the run IDs
	 */
	void keepSignsOfWaitingRuns(Set<String> ids) {
		documents.update(RunDocument.class,
				new Criteria().andOperator(where(RunDocument.ID).in(ids), openWith(RunState.WAITING)),
				new Update().set(RunDocument.SIGN_OF_LIFE, clock.instant().truncatedTo(ChronoUnit.MILLIS)));
	}

	/**
	 * Changes a run that waits after its turn into a failed run, in 1 operation of the database, so a second failure at the
	 * same time does not replace the first one.
	 *
	 * @param id      the run ID; nothing changes for one that no such run of the current tenant has
	 * @param endedAt the time of the failure, which is the end of the run, in milliseconds
	 * @param errors  the reasons
	 * @return {@code true} when the run waited and is failed now; {@code false} when nothing changed
	 */
	boolean failWaiting(String id, Instant endedAt, List<RunError> errors) {
		return endWaiting(id, RunState.FAILED, endedAt, errors, new Update());
	}

	/**
	 * Ends a run that waits as {@link #failWaiting} does, and keeps the nodes of its workflow in the same operation.
	 *
	 * @param state the end state
	 * @param nodes the alias of each node, which the run did not start
	 */
	void endWaiting(String id, RunState state, Instant endedAt, List<RunError> errors, List<String> nodes) {
		endWaiting(id, state, endedAt, errors, new Update().set(RunDocument.NODES, notStarted(nodes)));
	}

	private boolean endWaiting(String id, RunState state, Instant endedAt, List<RunError> errors, Update change) {
		return change(
				where(RunDocument.ID).is(id).andOperator(where(RunDocument.STATE).is(RunState.WAITING.text())), state,
				ended(change, endedAt, errors));
	}

	/**
	 * Stops a run without a turn, in 1 operation of the database. No engine has such a run, so this write is its end. The turn
	 * of a run has the opposite condition, so of a stop and a turn at the same time only 1 changes the run. The user ID of
	 * the sender goes, because the run gets no turn any more.
	 *
	 * @param id   the run ID
	 * @param stop the stop, with its time in milliseconds, which is the end of the run too
	 * @return {@code false} when nothing changed, because the run of the current tenant had its turn, ended or does not exist
	 */
	boolean stopBeforeTheTurn(String id, StopRequest stop) {
		return documents.update(RunDocument.class,
				waitsForItsTurn(stop.requestedAt()).and(RunDocument.ID).is(id).and(RunDocument.STOP).is(null),
				ended(new Update(), stop.requestedAt(), List.of()).set(RunDocument.STOP, StoredStop.of(stop))
					.set(RunDocument.STATE, RunState.STOPPED.text())
					.unset(RunDocument.SENDER_ID)) > 0;
	}

	/**
	 * The condition of a run without a turn at a time. It examines the latest start time, because the database keeps the
	 * state of a run that did not get its turn before it.
	 */
	private static Criteria waitsForItsTurn(Instant at) {
		return where(RunDocument.STATE).is(RunState.WAITING.text())
			.and(RunDocument.TURN_AT).is(null)
			.and(RunDocument.START_BEFORE).gt(at);
	}

	/** The condition of a run that can get its turn at a time: without the user ID of the sender, it gets none. */
	private static Criteria canGetItsTurn(Instant at) {
		return waitsForItsTurn(at).and(RunDocument.SENDER_ID).ne(null);
	}

	/**
	 * Keeps the stop of a run that had its turn, that did not end and that has no stop yet, in 1 operation of the database. So
	 * the first one of 2 stops at the same time stays, and a run that ends at the same time has the stop only when the stop
	 * came first. The state does not change: the engine decides what the stop prevents.
	 *
	 * @param id   the run ID
	 * @param stop the stop, with its time in milliseconds
	 * @return {@code true} when the run record has this stop now; {@code false} when nothing changed, because the run of the
	 *         current tenant ended, has a stop already or does not exist
	 */
	boolean keepStop(String id, StopRequest stop) {
		return documents.update(RunDocument.class,
				where(RunDocument.ID).is(id)
					.and(RunDocument.STOP).is(null)
					.orOperator(openWith(RunState.RUNNING), openWith(RunState.WAITING)),
				new Update().set(RunDocument.STOP, StoredStop.of(stop))) > 0;
	}

	/**
	 * Keeps a sign of life and the changed nodes of a run that started and did not end. The time of the sign of life is the
	 * one of this call. The first call changes the run that waits into a running one. The latest start time is no condition:
	 * the engine compares it directly before the start of the flow, and this write can come later, for example when the
	 * database answers slowly.
	 *
	 * @param id        the run ID
	 * @param startedAt the start of the run, in milliseconds
	 * @param nodes     each node of the run until a call was successful, and then the changed nodes, also none
	 * @return {@code false} when nothing changed, because the run of the current tenant ended or does not exist. A run whose
	 *         last sign of life is too old ended too.
	 */
	boolean keepRunning(String id, Instant startedAt, ChangedNodes nodes) {
		return change(where(RunDocument.ID).is(id), RunState.RUNNING,
				with(nodes, new Update().set(RunDocument.STARTED_AT, startedAt)
					.set(RunDocument.SIGN_OF_LIFE, clock.instant().truncatedTo(ChronoUnit.MILLIS))));
	}

	/**
	 * Ends a run that started. The change also has the start of the run, so the run record is complete when no other write
	 * of the run was successful.
	 *
	 * @param id        the run ID
	 * @param state     the end state
	 * @param startedAt the start of the run, in milliseconds
	 * @param endedAt   the end of the run, in milliseconds
	 * @param nodes     each node of the run, or the nodes that changed since the last successful write of the run
	 * @param errors    the reasons of a failed run, or the errors of a stopped run after its stop; empty for a completed run
	 * @return {@code false} when nothing changed, because the run of the current tenant ended already or does not exist. A
	 *         run whose last sign of life is too old ended too.
	 */
	boolean end(String id, RunState state, Instant startedAt, Instant endedAt, ChangedNodes nodes,
			List<RunError> errors) {
		return change(where(RunDocument.ID).is(id), state,
				with(nodes, ended(new Update(), endedAt, errors).set(RunDocument.STARTED_AT, startedAt)));
	}

	/**
	 * Finds the runs with a stop. The database gives only the run IDs, because a run record can have some megabytes.
	 *
	 * @param ids the run IDs to look for
	 * @return the run ID of each run of the current tenant that is one of them and that has a stop
	 */
	Set<String> findStopped(Set<String> ids) {
		return documents
			.findFields(RunDocument.class, where(RunDocument.ID).in(ids).and(RunDocument.STOP).ne(null), Sort.unsorted(),
					RunDocument.ID)
			.stream()
			.map(found -> found.getString(RunDocument.ID))
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * The only write of a state after the turn of a run. The condition has the states that can change into the new one, so no
	 * write changes an end state.
	 *
	 * @return {@code false} when no run record matches the condition
	 */
	private boolean change(Criteria run, RunState to, Update change) {
		return documents.update(RunDocument.class, run.orOperator(to.before().stream().map(this::openWith).toList()),
				change.set(RunDocument.STATE, to.text())) > 0;
	}

	/**
	 * @return the condition of an open run with this stored state: a run that waits after its turn or a started run, without
	 *         a run that is failed because its process is lost
	 */
	private Criteria openWith(RunState state) {
		Criteria stored = where(RunDocument.STATE).is(state.text()).andOperator(SignOfLife.isNotLost(clock.instant()));
		return state == RunState.WAITING ? stored.and(RunDocument.TURN_AT).ne(null) : stored;
	}

	private static Update ended(Update change, Instant endedAt, List<RunError> errors) {
		return change.set(RunDocument.ENDED_AT, endedAt)
			.set(RunDocument.ERRORS, errors.stream().map(StoredError::of).toList());
	}

	private static Map<String, StoredNode> notStarted(List<String> aliases) {
		Map<String, StoredNode> stored = new LinkedHashMap<>();
		aliases.forEach(alias -> stored.put(alias, StoredNode.of(RunNode.NOT_STARTED)));
		return stored;
	}

	/** Complete nodes replace the stored ones. Else the change names each field of each changed node. */
	private static Update with(ChangedNodes nodes, Update change) {
		if (!nodes.complete()) {
			nodes.byAlias().forEach((alias, node) -> change(StoredNode.of(node), alias, change));
			return change;
		}
		Map<String, StoredNode> stored = new LinkedHashMap<>();
		nodes.byAlias().forEach((alias, node) -> stored.put(alias, StoredNode.of(node)));
		return change.set(RunDocument.NODES, stored);
	}

	/**
	 * Names the fields and not the node. An alias can be the name of a field of a node, for example {@code state}. Spring
	 * Data then takes the path {@code nodes.state} for a field of a node, and writes to a wrong place.
	 */
	private static void change(StoredNode node, String alias, Update change) {
		node.forEachField((field, value) -> {
			String path = RunDocument.NODES + "." + alias + "." + field;
			if (value == null) {
				change.unset(path);
			}
			else {
				change.set(path, value);
			}
		});
	}

}
