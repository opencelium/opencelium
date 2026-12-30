package io.opencelium.core.trigger.webhook;

import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import io.opencelium.common.tenant.TenantId;

import static org.springframework.data.mongodb.core.query.Criteria.where;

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

	Optional<TenantId> findTenantOf(String webhookKey) {
		return Optional.ofNullable(mongo.findById(webhookKey, WebhookTenantsDocument.class))
			.map(stored -> TenantId.of(stored.tenantId()));
	}

	/// The tenant is in the condition, so that the webhook key of another tenant deletes nothing.
	void delete(String webhookKey, TenantId tenant) {
		mongo.remove(Query.query(where(WebhookTenantsDocument.ID).is(webhookKey)
			.and(WebhookTenantsDocument.TENANT_ID)
			.is(tenant.value())), WebhookTenantsDocument.class);
	}

}
