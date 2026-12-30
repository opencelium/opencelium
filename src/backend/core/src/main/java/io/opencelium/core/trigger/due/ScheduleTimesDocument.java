package io.opencelium.core.trigger.due;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/// No tenant document: a core instance must find the tenants with a due schedule without a look into the database of
/// each tenant. So it must hold no data of a schedule. `lastWrite` is random and no counter, because a tenant can lose
/// its entry and get a new one.
@Document(ScheduleTimesDocument.COLLECTION)
record ScheduleTimesDocument(@Id String tenantId, Instant nextRunAt, String lastWrite) {

	static final String COLLECTION = "schedule_times";

	static final String TENANT_ID = "tenantId";

	static final String NEXT_RUN_AT = "nextRunAt";

	static final String LAST_WRITE = "lastWrite";

}
