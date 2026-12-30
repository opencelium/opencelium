package io.opencelium.core.trigger.webhook;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class WebhookRepository {

	private final TenantDocuments documents;

	WebhookRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	void insert(WebhookDocument webhook) {
		documents.insert(webhook);
	}

	/// Without an access condition: the caller must examine the access level on the workflow, or the access key of a call.
	Optional<WebhookDocument> findByKey(String key) {
		return documents.findOne(WebhookDocument.class, where(WebhookDocument.ID).is(key));
	}

	void delete(String key) {
		documents.delete(WebhookDocument.class, where(WebhookDocument.ID).is(key));
	}

}
