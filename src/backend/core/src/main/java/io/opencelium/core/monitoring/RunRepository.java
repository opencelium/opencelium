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

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The runs collection, limited to the run records of the current tenant: each operation goes through the tenant-document
 * access, so a run record of another tenant looks like a run record that does not exist.
 */
@Repository
class RunRepository {

	private final TenantDocuments documents;

	private final Clock clock;

	/** @param clock the time of each sign of life, and the time that decides if a run is failed because its process is lost */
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
	 * Changes a run that waits into a failed run, in 1 operation of the database, so a second failure at the same time
	 * does not replace the first one. The condition examines the latest start time too, because the database keeps the
	 * state of a run that did not start before it.
	 *
	 * @param id      the run ID; nothing changes for one that no waiting run of the current tenant has
	 * @param endedAt the time of the failure, which is the end of the run, in milliseconds; nothing changes for a run whose
	 *                latest start time is not after it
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
		return change(where(RunDocument.ID).is(id)
			.and(RunDocument.START_BEFORE).gt(endedAt)
			.andOperator(where(RunDocument.STATE).is(RunState.WAITING.text())), state,
				ended(change, endedAt, errors));
	}

	/**
	 * Keeps the stop of a run that did not end and that has no stop yet, in 1 operation of the database. So the first one of
	 * 2 stops at the same time stays, and a run that ends at the same time has the stop only when the stop came first. The
	 * state does not change. The condition examines the latest start time of a run that waits and the last sign of life of a
	 * started run, because the database keeps the state of a run that is failed since one of these times.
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
					.orOperator(openWith(RunState.RUNNING),
							openWith(RunState.WAITING).and(RunDocument.START_BEFORE).gt(stop.requestedAt())),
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
	 * The only write of a state. The condition has the states that can change into the new one, so no write changes an end
	 * state.
	 *
	 * @return {@code false} when no run record matches the condition
	 */
	private boolean change(Criteria run, RunState to, Update change) {
		return documents.update(RunDocument.class, run.orOperator(to.before().stream().map(this::openWith).toList()),
				change.set(RunDocument.STATE, to.text())) > 0;
	}

	/** @return the condition of an open run with this stored state: without a run that is failed because its process is lost */
	private Criteria openWith(RunState state) {
		Criteria stored = where(RunDocument.STATE).is(state.text());
		return state == RunState.RUNNING ? stored.andOperator(SignOfLife.isNotLost(clock.instant())) : stored;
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
