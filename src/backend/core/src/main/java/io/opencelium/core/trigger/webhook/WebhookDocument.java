package io.opencelium.core.trigger.webhook;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

@Document(WebhookDocument.COLLECTION)
// The index is declared here, so that core makes it in the database of each tenant.
@CompoundIndex(name = "tenantId_workflowKey", def = "{ tenantId: 1, workflowKey: 1 }")
record WebhookDocument(@Id String id, String tenantId, String workflowKey, String name, boolean enabled, String callForm,
		String accessKeyHash) implements TenantDocument {

	static final String COLLECTION = "webhooks";

	static final String ID = "_id";

	CallForm readCallForm() {
		return CallForm.of(callForm)
			.orElseThrow(() -> new IllegalStateException("A stored webhook has an unknown call form."));
	}

	/// Without the name and the hash: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WebhookDocument[id=" + id + ", tenantId=" + tenantId + ", workflowKey=" + workflowKey + ", enabled="
				+ enabled + ", callForm=" + callForm + "]";
	}

}
