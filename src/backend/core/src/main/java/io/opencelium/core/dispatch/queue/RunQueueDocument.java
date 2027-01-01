package io.opencelium.core.dispatch.queue;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * No tenant document: a core instance must find the tenants with waiting or open runs without a look into the database of
 * each tenant. So it must hold no data of a run.
 */
@Document(RunQueueDocument.COLLECTION)
record RunQueueDocument(@Id String tenantId, Instant waitsSince, String lastStart) {

	static final String COLLECTION = "run_queues";

	static final String TENANT_ID = "tenantId";

	static final String WAITS_SINCE = "waitsSince";

	static final String LAST_START = "lastStart";

}
