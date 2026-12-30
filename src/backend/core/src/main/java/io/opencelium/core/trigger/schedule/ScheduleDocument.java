package io.opencelium.core.trigger.schedule;

import java.time.Instant;

import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.trigger.shared.RefusedStarts;

/// `nextRunAt` is null when the schedule is off, and when its rule has no time in the next 10 years any more. `skipped` is
/// null before the first skipped start.
@Document(ScheduleDocument.COLLECTION)
// The indexes are declared here, so that core makes them in the database of each tenant.
@CompoundIndex(name = "tenantId_workflowKey", def = "{ tenantId: 1, workflowKey: 1 }")
@CompoundIndex(name = "tenantId_enabled_nextRunAt", def = "{ tenantId: 1, enabled: 1, nextRunAt: 1 }")
record ScheduleDocument(@Id String id, String tenantId, String workflowKey, String name, String cron, boolean enabled,
		@Nullable Instant nextRunAt, @Nullable RefusedStarts skipped) implements TenantDocument {

	static final String COLLECTION = "schedules";

	static final String ID = "_id";

	static final String WORKFLOW_KEY = "workflowKey";

	static final String NAME = "name";

	static final String CRON = "cron";

	static final String ENABLED = "enabled";

	static final String NEXT_RUN_AT = "nextRunAt";

	/// Remove the field and never set it to null: MongoDB cannot count in a field that holds null.
	static final String SKIPPED = "skipped";

	static final String SKIPPED_COUNT = SKIPPED + ".count";

	static final String LAST_SKIPPED_AT = SKIPPED + ".lastAt";

	static final String LAST_SKIPPED_CODE = SKIPPED + ".code";

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "ScheduleDocument[id=" + id + ", tenantId=" + tenantId + ", workflowKey=" + workflowKey + ", enabled="
				+ enabled + ", nextRunAt=" + nextRunAt + "]";
	}

}
