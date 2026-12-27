package io.opencelium.core.dispatch.queue;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.tenant.TenantId;

import static org.springframework.data.mongodb.core.query.Criteria.where;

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
		mongo.upsert(entryOf(tenant.value()), aStart().setOnInsert(RunQueueDocument.WAITS_SINCE, clock.instant()),
				RunQueueDocument.class);
	}

	/**
	 * Keeps that the tenant starts a run while no other run of it waits. The wait of the tenant begins now, also when it has an
	 * entry: while no place is free, the entry stays after the turn of the last waiting run, with the time of this turn.
	 */
	void keepFirstStart(TenantId tenant) {
		mongo.upsert(entryOf(tenant.value()), aStart().set(RunQueueDocument.WAITS_SINCE, clock.instant()),
				RunQueueDocument.class);
	}

	/** @return the entry of each tenant, and the tenant that waits longest for a turn comes first */
	List<RunQueueDocument> findAll() {
		// The ID gives tenants with the same time 1 sequence in each core instance.
		return mongo.find(new Query().with(Sort.by(RunQueueDocument.WAITS_SINCE, RunQueueDocument.TENANT_ID)),
				RunQueueDocument.class);
	}

	/** Keeps that a run of the tenant gets its turn, so that the wait of the tenant for its next turn begins now. */
	void keepTurn(TenantId tenant) {
		mongo.updateFirst(entryOf(tenant.value()), Update.update(RunQueueDocument.WAITS_SINCE, clock.instant()),
				RunQueueDocument.class);
	}

	/**
	 * Removes the entry of a tenant without a waiting run.
	 *
	 * @param found the entry from before the search for a waiting run
	 * @return {@code false} when nothing changed, because the tenant started a run after the read of the entry
	 */
	boolean remove(RunQueueDocument found) {
		Query unchanged = entryOf(found.tenantId())
			.addCriteria(where(RunQueueDocument.LAST_START).is(found.lastStart()));
		return mongo.remove(unchanged, RunQueueDocument.class).getDeletedCount() > 0;
	}

	private static Update aStart() {
		return Update.update(RunQueueDocument.LAST_START, UUID.randomUUID().toString());
	}

	private static Query entryOf(String tenantId) {
		return Query.query(where(RunQueueDocument.TENANT_ID).is(tenantId));
	}

}
