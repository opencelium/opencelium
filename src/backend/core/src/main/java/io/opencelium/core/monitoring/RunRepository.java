package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.schema.JsonSchemaObject;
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

	/**
	 * Stores a new run record. For a run that reserves its workflow, the database decides in the same operation if another
	 * run has the reservation.
	 *
	 * @return {@code false} when another run of the current tenant has the reservation of the workflow; the database does not
	 *         have the new run record then
	 * @throws DuplicateKeyException when a run without a reservation has the run ID of another run
	 */
	boolean insert(RunDocument run) {
		try {
			documents.insert(run);
			return true;
		}
		catch (DuplicateKeyException refused) {
			// Only the run ID and the reservation are unique, and 2 equal random run IDs are not a practical case.
			if (run.reservedWorkflow() == null) {
				throw refused;
			}
			return false;
		}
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
	 * ID, so each core instance finds the same run. The database gives only this 1 run, because many runs can wait.
	 * <p>
	 * The condition is the one of {@link #giveTurn}. With a wider one, a run that never gets a turn could stay the first one,
	 * and no run after it would start.
	 * <p>
	 * When another waiting run has the reservation of the same workflow, the result is that run. Until its end, the database
	 * refuses each other reservation of the workflow. So without this change of the sequence, the oldest run could stay the
	 * first one without a turn, and no run after it would start.
	 *
	 * @param at               the time of the look, in milliseconds
	 * @param without          the run IDs that the caller knows already; the method leaves them out
	 * @param withoutWorkflows the workflow keys whose runs the method leaves out
	 * @return the run; nothing when no other run of the current tenant can get a turn
	 */
	Optional<WaitingRun> findOldestWaiting(Instant at, Set<String> without, Set<String> withoutWorkflows) {
		return findOldestWaiting(at, without, where(RunDocument.WORKFLOW_KEY).nin(withoutWorkflows))
			.map(oldest -> findOldestWaiting(at, without,
					where(RunDocument.RESERVED_WORKFLOW).is(oldest.workflowKey())).orElse(oldest));
	}

	private Optional<WaitingRun> findOldestWaiting(Instant at, Set<String> without, Criteria ofTheWorkflows) {
		return documents
			.findFirstFields(RunDocument.class,
					canGetItsTurn(at).and(RunDocument.ID).nin(without).andOperator(ofTheWorkflows),
					Sort.by(RunDocument.REQUESTED_AT, RunDocument.ID), RunDocument.WORKFLOW_KEY)
			.map(found -> new WaitingRun(found.getString(RunDocument.ID), found.getString(RunDocument.WORKFLOW_KEY)));
	}

	/**
	 * Finds the workflows with a run that had its turn and whose end is not in the database. A run of a lost process counts
	 * until {@link #keepCalculatedEnd} wrote its end.
	 * <p>
	 * Each other reserved workflow counts too, whatever the rest of the run record shows, because the database refuses the
	 * turn of each other run of it. The 1 exception is the reservation of a run that can still get its turn: this run must not
	 * hold itself. A run record with neither a workflow key nor a reservation belongs to no workflow.
	 *
	 * @param at the time of the search, in milliseconds, which decides if a run can still get its turn
	 * @return the workflow keys
	 */
	Set<String> findWorkflowsWithAnOpenRun(Instant at) {
		Criteria open = isText(RunDocument.WORKFLOW_KEY).orOperator(afterTheTurn(RunState.WAITING),
				afterTheTurn(RunState.RUNNING));
		return Stream
			.concat(valuesOf(RunDocument.WORKFLOW_KEY, open),
					valuesOf(RunDocument.RESERVED_WORKFLOW,
							isText(RunDocument.RESERVED_WORKFLOW).norOperator(canGetItsTurn(at))))
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Tells if the workflow has a run that waits or is open, or a reservation, whatever the rest of the run record shows. The
	 * time is no condition: a run counts until {@link #keepCalculatedEnd} wrote its end.
	 *
	 * @param workflowKey the workflow key
	 */
	boolean hasRunWithoutAnEnd(String workflowKey) {
		// 2 searches: in 1 search with both conditions, the database uses no index for the reservations.
		return exists(where(RunDocument.WORKFLOW_KEY).is(workflowKey)
			.and(RunDocument.STATE)
			.in(RunState.WAITING.text(), RunState.RUNNING.text()))
				|| exists(where(RunDocument.RESERVED_WORKFLOW).is(workflowKey));
	}

	/**
	 * Tells if another run of the current tenant has the reservation of the workflow of a run.
	 *
	 * @param run the run, whose own reservation does not count
	 */
	boolean isReservedByAnotherRun(WaitingRun run) {
		return exists(where(RunDocument.RESERVED_WORKFLOW).is(run.workflowKey()).and(RunDocument.ID).ne(run.run()));
	}

	/**
	 * Finds the places of the current tenant that a run reserves, of all core instances. A run of a lost process counts until
	 * {@link #keepCalculatedEnd} wrote its end.
	 *
	 * @return the numbers of the places
	 */
	Set<Integer> findReservedPlaces() {
		return documents
			.findFields(RunDocument.class, reservesAPlace(), Sort.unsorted(), RunDocument.RESERVED_PLACE)
			.stream()
			.map(found -> found.get(RunDocument.RESERVED_PLACE, Number.class).intValue())
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Counts the places that {@link #findReservedPlaces} finds.
	 *
	 * @param without the run IDs of the runs whose places do not count
	 * @param most    the number at which the database stops the count, 1 or more
	 * @return the number of these places, or {@code most} when there are more of them
	 */
	long countReservedPlaces(Set<String> without, int most) {
		return documents.countUpTo(RunDocument.class, reservesAPlace().and(RunDocument.ID).nin(without), most);
	}

	private boolean exists(Criteria run) {
		return documents.countUpTo(RunDocument.class, run, 1) > 0;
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
		return documents.countUpTo(RunDocument.class,
				canGetItsTurn(at).andOperator(where(RunDocument.WORKFLOW_KEY).is(workflowKey)), most);
	}

	/**
	 * Gives a run its turn, in 1 operation of the database. So a run gets 1 turn, also when 2 core instances try it at the
	 * same time, and a stop or the latest start time before the turn leaves none. The turn is the first sign of life of the
	 * run. It removes the user ID of the sender, which no later step needs. A waiting run record without this ID comes from a
	 * version without a turn, and it gets none. A damaged one without a workflow key gets none either.
	 *
	 * @param id the run ID
	 * @param at the time of the turn, in milliseconds
	 * @return the run record from before the turn; nothing when nothing changed, because no run of the current tenant with the
	 *         run ID waits for a turn
	 * @throws org.springframework.data.mapping.MappingException when the stored run record is damaged; the run has its turn
	 *                                                           then
	 */
	Optional<RunDocument> giveTurn(String id, Instant at) {
		return giveTurn(id, at, new Update());
	}

	/**
	 * Gives a run its turn as {@link #giveTurn(String, Instant)} does, and writes its reservations in the same operation. The
	 * write of the end of the run removes them.
	 *
	 * @param ofTheWorkflow {@code true} when the run reserves its workflow
	 * @param place         the number of the place of the tenant that the run reserves; empty for a run without one
	 * @throws DuplicateKeyException when another run of the current tenant has 1 of these reservations; the run waits as
	 *                               before then, without any of them
	 */
	Optional<RunDocument> giveTurnWithReservations(WaitingRun run, boolean ofTheWorkflow, OptionalInt place, Instant at) {
		Update reservations = new Update();
		if (ofTheWorkflow) {
			reservations.set(RunDocument.RESERVED_WORKFLOW, run.workflowKey());
		}
		place.ifPresent(number -> reservations.set(RunDocument.RESERVED_PLACE, number));
		return giveTurn(run.run(), at, reservations);
	}

	private Optional<RunDocument> giveTurn(String id, Instant at, Update change) {
		return documents.findAndModify(RunDocument.class, canGetItsTurn(at).and(RunDocument.ID).is(id),
				change.set(RunDocument.TURN_AT, at)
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
		return withoutATurn().and(RunDocument.START_BEFORE).gt(at);
	}

	private static Criteria withoutATurn() {
		return where(RunDocument.STATE).is(RunState.WAITING.text()).and(RunDocument.TURN_AT).is(null);
	}

	/**
	 * The condition of a run that can get its turn at a time. The turn needs the user ID of the sender and the workflow key,
	 * so a run without one of them gets none.
	 */
	private static Criteria canGetItsTurn(Instant at) {
		return waitsForItsTurn(at).and(RunDocument.SENDER_ID)
			.ne(null)
			.and(RunDocument.WORKFLOW_KEY)
			.type(JsonSchemaObject.Type.stringType());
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
	 * @param errors    the reasons of a failed run, or the errors of a stopped run after its stop, and then for each end state
	 *                  the errors of the nodes whose failure did not stop the run
	 * @return {@code false} when nothing changed, because the run of the current tenant ended already or does not exist. A
	 *         run whose last sign of life is too old ended too.
	 */
	boolean end(String id, RunState state, Instant startedAt, Instant endedAt, ChangedNodes nodes,
			List<RunError> errors) {
		return change(where(RunDocument.ID).is(id), state,
				with(nodes, ended(new Update(), endedAt, errors).set(RunDocument.STARTED_AT, startedAt)));
	}

	/**
	 * Finds the runs that ended because of the time while the database keeps an earlier state: each run without a turn at its
	 * latest start time, and each run after its turn whose process is lost. The database gives only the run IDs, because a run
	 * record can have some megabytes.
	 * <p>
	 * The result also has each damaged run that can hold its workflow or a place of its tenant and that would never come to
	 * such an end: its latest start time or its last sign of life is no time, or it has a reservation without the state of an
	 * open run.
	 *
	 * @param at the time of the search, in milliseconds
	 */
	List<String> findWithACalculatedEnd(Instant at) {
		return idsOf(endedAt(at), withoutAnOpenState(isText(RunDocument.RESERVED_WORKFLOW)),
				withoutAnOpenState(reservesAPlace()));
	}

	/**
	 * Finds the runs of 1 workflow that ended because of the time, as {@link #findWithACalculatedEnd} does for all workflows.
	 *
	 * @param workflowKey the workflow key
	 */
	List<String> findWithACalculatedEndOf(String workflowKey, Instant at) {
		return idsOf(endedAt(at).and(RunDocument.WORKFLOW_KEY).is(workflowKey),
				withoutAnOpenState(where(RunDocument.RESERVED_WORKFLOW).is(workflowKey)));
	}

	/** 1 search for each condition: in 1 search with all of them, the database uses no index for the reservations. */
	private List<String> idsOf(Criteria... conditions) {
		return Stream.of(conditions).flatMap(condition -> valuesOf(RunDocument.ID, condition)).distinct().toList();
	}

	/**
	 * The condition of a run that did not end in the database, and that ended at this time or before it. A latest start time
	 * that is no time is never later than another time, so its run ended too.
	 */
	private static Criteria endedAt(Instant at) {
		return new Criteria().orOperator(withoutATurn().and(RunDocument.START_BEFORE).not().gt(at),
				afterTheTurn(RunState.WAITING).andOperator(SignOfLife.isLost(at)),
				afterTheTurn(RunState.RUNNING).andOperator(SignOfLife.isLost(at)));
	}

	/**
	 * Core writes no such run record: the start or the turn of a run writes a reservation, and each write of an end removes it.
	 *
	 * @param reserved the condition of a run with a reservation
	 */
	private static Criteria withoutAnOpenState(Criteria reserved) {
		return reserved.and(RunDocument.STATE).nin(RunState.WAITING.text(), RunState.RUNNING.text());
	}

	/** A value of another type can come only from a damaged run record. */
	private static Criteria isText(String field) {
		return where(field).type(JsonSchemaObject.Type.stringType());
	}

	/** The numbers of the places start at 1. No value of another type matches this comparison. */
	private static Criteria reservesAPlace() {
		return where(RunDocument.RESERVED_PLACE).gte(1);
	}

	/** @return the text in the field of each run record that matches the condition, which must exclude another type */
	private Stream<String> valuesOf(String field, Criteria condition) {
		return documents.findFields(RunDocument.class, condition, Sort.unsorted(), field)
			.stream()
			.map(found -> found.getString(field));
	}

	/**
	 * Writes the end of a run that a read calculates from the time. The condition is the one of the search. So nothing
	 * changes when the run got a turn, a sign of life or an end after the read of its run record, because the calculated end
	 * is not correct then. A stop in the meantime stays.
	 *
	 * @param stored     the run record without the end
	 * @param calculated the same run record with the calculated end
	 */
	void keepCalculatedEnd(RunDocument stored, RunView calculated) {
		Update change = ended(new Update(), calculated.endedAt(), calculated.errors())
			.set(RunDocument.STATE, calculated.state().text())
			.unset(RunDocument.SENDER_ID);
		documents.update(RunDocument.class,
				where(RunDocument.ID).is(stored.id())
					.and(RunDocument.STATE).is(stored.state())
					.orOperator(endedAt(clock.instant()), withoutAnOpenState(isText(RunDocument.RESERVED_WORKFLOW)),
							withoutAnOpenState(reservesAPlace())),
				calculated.nodes() == null ? change : with(new ChangedNodes(calculated.nodes(), true), change));
	}

	/**
	 * Finds the runs with a stop. The database gives only the run IDs, because a run record can have some megabytes.
	 *
	 * @param ids the run IDs to look for
	 * @return the run ID of each run of the current tenant that is one of them and that has a stop
	 */
	Set<String> findStopped(Set<String> ids) {
		return valuesOf(RunDocument.ID, where(RunDocument.ID).in(ids).and(RunDocument.STOP).ne(null))
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Each write of a state after the turn of a run, except the one of a calculated end. The condition has the states that can
	 * change into the new one, so no write changes an end state.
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
		return afterTheTurn(state).andOperator(SignOfLife.isNotLost(clock.instant()));
	}

	/** The condition of a run with this stored state, waiting or running, that had its turn. */
	private static Criteria afterTheTurn(RunState state) {
		Criteria stored = where(RunDocument.STATE).is(state.text());
		return state == RunState.WAITING ? stored.and(RunDocument.TURN_AT).ne(null) : stored;
	}

	/** Each write of an end has this change, so no reservation of a run stays after its end. */
	private static Update ended(Update change, Instant endedAt, List<RunError> errors) {
		return change.set(RunDocument.ENDED_AT, endedAt)
			.set(RunDocument.ERRORS, errors.stream().map(StoredError::of).toList())
			.unset(RunDocument.RESERVED_WORKFLOW)
			.unset(RunDocument.RESERVED_PLACE);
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
