package io.opencelium.core.monitoring;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * The run record of 1 run, a tenant document of the tenant of its workflow. It holds the name and the revision number of
 * the workflow and the username of the sender as they were at the start, so it stays correct after a change of the
 * workflow and after a delete of the OpenCelium user.
 *
 * @param id                the run ID: a random value that does not change and gives no access
 * @param workflowKey       the workflow key; the access level on this workflow decides who reads the run record
 * @param workflowName      the workflow name at the start
 * @param workflowRevision  the revision number of the workflow at the start
 * @param startedByKind     the kind of the sender
 * @param startedByUsername the username of the sender at the start
 * @param state             the text of the {@link RunState}. A run that waits keeps {@code waiting} also after its latest
 *                          start time: the time gives the state then, and not a write.
 * @param requestedAt       the time of the request that started the run
 * @param startBefore       the latest start time of the run
 */
@Document(RunDocument.COLLECTION)
record RunDocument(@Id String id, String tenantId, String workflowKey, String workflowName, long workflowRevision,
		String startedByKind, String startedByUsername, String state, Instant requestedAt, Instant startBefore)
		implements TenantDocument {

	static final String COLLECTION = "runs";

	static final String ID = "_id";

	/** Without the workflow name and the username: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunDocument[id=" + id + ", tenantId=" + tenantId + ", workflowKey=" + workflowKey
				+ ", workflowRevision=" + workflowRevision + ", state=" + state + ", requestedAt=" + requestedAt
				+ ", startBefore=" + startBefore + "]";
	}

}
