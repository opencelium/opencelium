package io.opencelium.core.trigger.due;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;

import io.opencelium.common.tenant.TenantId;

@Repository
class ScheduleTimesRepository {

	private final MongoTemplate mongo;

	ScheduleTimesRepository(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	/// Never moves the time of the tenant to a later one. Also without an earlier time, this is a write, and
	/// [#keepTheEarliest] must find out about it.
	void keepIfEarlier(TenantId tenant, Instant nextRunAt) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	List<ScheduleTimesDocument> findDue(Instant at) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/// Changes nothing when another write came after the read of the entry. The earliest time is null when no schedule of
	/// the tenant has a next time, and then the tenant loses its entry.
	void keepTheEarliest(ScheduleTimesDocument read, @Nullable Instant earliest) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
