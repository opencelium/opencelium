package io.opencelium.core.trigger.webhook;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;

import io.opencelium.common.tenant.TenantId;

@Repository
class WebhookTenantsRepository {

	private final MongoTemplate mongo;

	WebhookTenantsRepository(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	/// False when a webhook has the key already, also a webhook of another tenant.
	boolean keepIfNew(String webhookKey, TenantId tenant) {
		try {
			mongo.insert(new WebhookTenantsDocument(webhookKey, tenant.value()));
			return true;
		}
		catch (DuplicateKeyException inUse) {
			return false;
		}
	}

}
