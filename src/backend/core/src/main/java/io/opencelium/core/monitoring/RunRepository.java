package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.core.monitoring.RunDocument.StoredError;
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
	 * @param error   the reason
	 */
	void failWaiting(String id, Instant endedAt, RunError error) {
		documents.update(RunDocument.class,
				where(RunDocument.ID).is(id)
					.and(RunDocument.STATE).is(RunState.WAITING.text())
					.and(RunDocument.START_BEFORE).gt(endedAt),
				new Update().set(RunDocument.STATE, RunState.FAILED.text())
					.set(RunDocument.ENDED_AT, endedAt)
					.set(RunDocument.ERRORS, List.of(StoredError.of(error))));
	}

}
