package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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

	RunRepository(TenantDocuments documents) {
		this.documents = documents;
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
	 */
	void failWaiting(String id, Instant endedAt, List<RunError> errors) {
		endWaiting(id, RunState.FAILED, endedAt, errors, new Update());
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

	private void endWaiting(String id, RunState state, Instant endedAt, List<RunError> errors, Update change) {
		change(where(RunDocument.ID).is(id)
			.and(RunDocument.START_BEFORE).gt(endedAt)
			.andOperator(where(RunDocument.STATE).is(RunState.WAITING.text())), state,
				ended(change, endedAt, errors));
	}

	/**
	 * Keeps the stop of a run that did not end and that has no stop yet, in 1 operation of the database. So the first one of
	 * 2 stops at the same time stays, and a run that ends at the same time has the stop only when the stop came first. The
	 * state does not change. The condition examines the latest start time of a run that waits, because the database keeps the
	 * state of a run that did not start before it.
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
					.orOperator(where(RunDocument.STATE).is(RunState.RUNNING.text()),
							where(RunDocument.STATE).is(RunState.WAITING.text())
								.and(RunDocument.START_BEFORE).gt(stop.requestedAt())),
				new Update().set(RunDocument.STOP, StoredStop.of(stop))) > 0;
	}

	/**
	 * Changes a run that waits into a running one, with each node as not started. The latest start time is no condition:
	 * the engine compares it directly before the start of the flow, and this write can come later, for example when the
	 * database answers slowly.
	 *
	 * @param id        the run ID; nothing changes for a run of the current tenant that does not wait, or that ended
	 * @param startedAt the start of the run, in milliseconds
	 * @param nodes     the alias of each node
	 */
	void start(String id, Instant startedAt, List<String> nodes) {
		change(where(RunDocument.ID).is(id), RunState.RUNNING,
				new Update().set(RunDocument.STARTED_AT, startedAt).set(RunDocument.NODES, notStarted(nodes)));
	}

	/**
	 * Ends a run that started. The change also has the start of the run, so the run record is complete when the write of the
	 * start failed.
	 *
	 * @param id        the run ID; nothing changes for a run of the current tenant that ended
	 * @param state     the end state
	 * @param startedAt the start of the run, in milliseconds
	 * @param endedAt   the end of the run, in milliseconds
	 * @param nodes     each node at the end of the run, by its alias
	 * @param errors    the reasons of a failed run, or the errors of a stopped run after its stop; empty for a completed run
	 */
	void end(String id, RunState state, Instant startedAt, Instant endedAt, Map<String, RunNode> nodes,
			List<RunError> errors) {
		change(where(RunDocument.ID).is(id), state,
				ended(new Update(), endedAt, errors).set(RunDocument.STARTED_AT, startedAt)
					.set(RunDocument.NODES, storedOf(nodes)));
	}

	/**
	 * The only write of a state. The condition has the states that can change into the new one, so no write changes an end
	 * state.
	 */
	private void change(Criteria run, RunState to, Update change) {
		documents.update(RunDocument.class,
				run.and(RunDocument.STATE).in(to.before().stream().map(RunState::text).toList()),
				change.set(RunDocument.STATE, to.text()));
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

	private static Map<String, StoredNode> storedOf(Map<String, RunNode> nodes) {
		Map<String, StoredNode> stored = new LinkedHashMap<>();
		nodes.forEach((alias, node) -> stored.put(alias, StoredNode.of(node)));
		return stored;
	}

}
