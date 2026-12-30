package io.opencelium.core.trigger.due;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.tenant.TenantId;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class ScheduleTimesRepository {

	private final MongoTemplate mongo;

	ScheduleTimesRepository(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	/// Never moves the time of the tenant to a later one. Also without an earlier time, this is a write, and
	/// [#keepTheEarliest] must find out about it.
	void keepIfEarlier(TenantId tenant, Instant nextRunAt) {
		mongo.upsert(Query.query(where(ScheduleTimesDocument.TENANT_ID).is(tenant.value())),
				new Update().min(ScheduleTimesDocument.NEXT_RUN_AT, nextRunAt)
					.set(ScheduleTimesDocument.LAST_WRITE, UUID.randomUUID().toString()),
				ScheduleTimesDocument.class);
	}

	List<ScheduleTimesDocument> findDue(Instant at) {
		return mongo.find(Query.query(where(ScheduleTimesDocument.NEXT_RUN_AT).lte(at)), ScheduleTimesDocument.class);
	}

	/// Changes nothing when another write came after the read of the entry. The earliest time is null when no schedule of
	/// the tenant has a next time, and then the tenant loses its entry.
	void keepTheEarliest(ScheduleTimesDocument read, @Nullable Instant earliest) {
		Query unchanged = Query.query(where(ScheduleTimesDocument.TENANT_ID).is(read.tenantId())
			.and(ScheduleTimesDocument.LAST_WRITE).is(read.lastWrite()));
		if (earliest == null) {
			mongo.remove(unchanged, ScheduleTimesDocument.class);
		}
		else {
			mongo.updateFirst(unchanged, Update.update(ScheduleTimesDocument.NEXT_RUN_AT, earliest),
					ScheduleTimesDocument.class);
		}
	}

}
