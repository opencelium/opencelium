package io.opencelium.core.trigger.webhook;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/// No tenant document: a call has no session JWT, so core must find its tenant without a look into the database of each
/// tenant. So it must hold no other data of a webhook.
@Document(WebhookTenantsDocument.COLLECTION)
record WebhookTenantsDocument(@Id String webhookKey, String tenantId) {

	static final String COLLECTION = "webhook_tenants";

	static final String ID = "_id";

	static final String TENANT_ID = "tenantId";

}
