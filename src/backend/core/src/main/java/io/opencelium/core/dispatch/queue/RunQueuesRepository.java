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

@Repository
class RunQueuesRepository {

	private final MongoTemplate mongo;

	private final Clock clock;

	RunQueuesRepository(MongoTemplate mongo, Clock clock) {
		this.mongo = mongo;
		this.clock = clock;
	}

	void keepStart(TenantId tenant) {
		mongo.upsert(entryOf(tenant.value()), aStart().setOnInsert(RunQueueDocument.WAITS_SINCE, clock.instant()),
				RunQueueDocument.class);
	}

	/**
	 * Sets the start of the wait also for a tenant with an entry: while no place is free, the entry stays after the
	 * turn of the last waiting run, with the time of this turn.
	 */
	void keepFirstStart(TenantId tenant) {
		mongo.upsert(entryOf(tenant.value()), aStart().set(RunQueueDocument.WAITS_SINCE, clock.instant()),
				RunQueueDocument.class);
	}

	List<RunQueueDocument> findAll() {
		// The tenant ID gives tenants with the same time 1 sequence in each core instance.
		return mongo.find(new Query().with(Sort.by(RunQueueDocument.WAITS_SINCE, RunQueueDocument.TENANT_ID)),
				RunQueueDocument.class);
	}

	void keepTurn(TenantId tenant) {
		mongo.updateFirst(entryOf(tenant.value()), Update.update(RunQueueDocument.WAITS_SINCE, clock.instant()),
				RunQueueDocument.class);
	}

	boolean remove(RunQueueDocument found) {
		Query unchanged = entryOf(found.tenantId())
			.addCriteria(where(RunQueueDocument.LAST_START).is(found.lastStart()));
		return mongo.remove(unchanged, RunQueueDocument.class).getDeletedCount() > 0;
	}

	/** Random and no counter: a remove must find out about a start also when the tenant has a new entry by then. */
	private static Update aStart() {
		return Update.update(RunQueueDocument.LAST_START, UUID.randomUUID().toString());
	}

	private static Query entryOf(String tenantId) {
		return Query.query(where(RunQueueDocument.TENANT_ID).is(tenantId));
	}

}
