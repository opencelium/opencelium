package io.opencelium.core.dispatch.queue;

import java.time.Clock;
import java.util.List;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;

import io.opencelium.common.tenant.TenantId;

/**
 * The tenants with waiting runs, in the database that the yml file names. The entries are data of the installation, so no
 * operation needs a current tenant.
 */
@Repository
class RunQueuesRepository {

	private final MongoTemplate mongo;

	private final Clock clock;

	/**
	 * @param mongo the template of the database that the yml file names
	 * @param clock the time of a start and of a turn
	 */
	RunQueuesRepository(MongoTemplate mongo, Clock clock) {
		this.mongo = mongo;
		this.clock = clock;
	}

	/**
	 * Keeps that the tenant starts a run. The wait of a tenant without an entry begins now. A tenant with an entry keeps the
	 * start of its wait.
	 */
	void keepStart(TenantId tenant) {
		throw new UnsupportedOperationException("not implemented");
	}

	/** @return the entry of each tenant, and the tenant that waits longest for a turn comes first */
	List<RunQueueDocument> findAll() {
		throw new UnsupportedOperationException("not implemented");
	}

	/** Keeps that a run of the tenant got its turn, so that the wait of the tenant for its next turn begins now. */
	void keepTurn(TenantId tenant) {
		throw new UnsupportedOperationException("not implemented");
	}

	/**
	 * Removes the entry of a tenant without a waiting run.
	 *
	 * @param found the entry from before the search for a waiting run
	 * @return {@code false} when nothing changed, because the tenant started a run after the read of the entry
	 */
	boolean remove(RunQueueDocument found) {
		throw new UnsupportedOperationException("not implemented");
	}

}
