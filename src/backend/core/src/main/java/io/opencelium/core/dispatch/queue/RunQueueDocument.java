package io.opencelium.core.dispatch.queue;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The entry of 1 tenant with waiting runs. It is data of the installation and no tenant document, so a core instance finds
 * the tenants with waiting runs without a look into the database of each tenant. It holds no data of a run.
 *
 * @param tenantId   the tenant, which has 1 entry at the most
 * @param waitsSince the start of the wait of the tenant for a turn: its last start while no other run of it waited, or its
 *                   last turn after this start
 * @param lastStart  a random value that each start of the tenant writes new, so that a remove finds out about a start after
 *                   the read of the entry, also when the tenant has a new entry then
 */
@Document(RunQueueDocument.COLLECTION)
record RunQueueDocument(@Id String tenantId, Instant waitsSince, String lastStart) {

	static final String COLLECTION = "run_queues";

	static final String TENANT_ID = "tenantId";

	static final String WAITS_SINCE = "waitsSince";

	static final String LAST_START = "lastStart";

}
