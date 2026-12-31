package io.opencelium.core.trigger.webhook;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.trigger.webhook.WebhookDocument.StoredParameter;
import io.opencelium.core.trigger.webhook.WebhookDocument.StoredSignature;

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

	/// Without an access condition: the caller must examine the access level on the workflow, or the access key or the
	/// signature of a call.
	Optional<WebhookDocument> findByKey(String key) {
		return documents.findOne(WebhookDocument.class, where(WebhookDocument.ID).is(key));
	}

	/// Without an access condition, the same as [#findByKey].
	List<WebhookDocument> findByWorkflowKeys(Collection<String> workflowKeys) {
		return documents.find(WebhookDocument.class, where(WebhookDocument.WORKFLOW_KEY).in(workflowKeys));
	}

	/// The workflow key of each webhook that is on, by the webhook key. Without an access condition, the same as
	/// [#findByKey].
	Map<String, String> findSwitchedOn(Collection<String> workflowKeys) {
		Map<String, String> found = new LinkedHashMap<>();
		documents
			.findFields(WebhookDocument.class,
					where(WebhookDocument.WORKFLOW_KEY).in(workflowKeys).and(WebhookDocument.ENABLED).is(true),
					Sort.unsorted(), WebhookDocument.WORKFLOW_KEY)
			.forEach(fields -> found.put(fields.getString(WebhookDocument.ID),
					fields.getString(WebhookDocument.WORKFLOW_KEY)));
		return found;
	}

	/// Without an access condition, the same as [#findByKey].
	List<String> findKeysOf(String workflowKey) {
		return documents
			.findFields(WebhookDocument.class, where(WebhookDocument.WORKFLOW_KEY).is(workflowKey), Sort.unsorted(),
					WebhookDocument.ID)
			.stream()
			.map(fields -> fields.getString(WebhookDocument.ID))
			.toList();
	}

	/// Gives the webhook after the change, and empty when it is gone. Only the fields of the change are in the write:
	/// another request can switch the webhook off or replace its access key at the same time.
	Optional<WebhookDocument> change(String key, ChangeFields change) {
		Update update = updateOf(change);
		if (update.getUpdateObject().isEmpty()) {
			// The database client refuses a write without a field.
			return findByKey(key);
		}
		return documents.findAndModify(WebhookDocument.class, where(WebhookDocument.ID).is(key), update)
			.map(before -> before.changedTo(change));
	}

	private static Update updateOf(ChangeFields change) {
		Update update = new Update();
		if (change.name() != null) {
			update.set(WebhookDocument.NAME, change.name());
		}
		if (change.enabled() != null) {
			update.set(WebhookDocument.ENABLED, change.enabled());
		}
		if (change.callForm() != null) {
			update.set(WebhookDocument.CALL_FORM, change.callForm().text());
		}
		if (change.signature() != null) {
			update.set(WebhookDocument.SIGNATURE, StoredSignature.of(change.signature()));
		}
		if (change.parameters() != null) {
			update.set(WebhookDocument.PARAMETERS, StoredParameter.listOf(change.parameters()));
		}
		return update;
	}

	/// The same as [#change], and the same write gives the webhook its first access key. Empty also when it has one
	/// already: then no response may show the new one.
	Optional<WebhookDocument> changeWithTheFirstAccessKey(String key, ChangeFields change, String accessKeyHash) {
		return changeWithTheFirstKey(key, change, WebhookDocument.ACCESS_KEY_HASH, accessKeyHash);
	}

	/// The same as [#changeWithTheFirstAccessKey], for the signature key.
	Optional<WebhookDocument> changeWithTheFirstSignatureKey(String key, ChangeFields change, String secretId) {
		return changeWithTheFirstKey(key, change, WebhookDocument.SIGNATURE_KEY_ID, secretId);
	}

	private Optional<WebhookDocument> changeWithTheFirstKey(String key, ChangeFields change, String field,
			String value) {
		return documents
			.findAndModify(WebhookDocument.class, where(WebhookDocument.ID).is(key).and(field).is(null),
					updateOf(change).set(field, value))
			.map(before -> before.changedTo(change));
	}

	/// Gives the webhook with its old hash, and empty when it is gone.
	Optional<WebhookDocument> replaceAccessKeyHash(String key, String accessKeyHash) {
		return documents.findAndModify(WebhookDocument.class, where(WebhookDocument.ID).is(key),
				new Update().set(WebhookDocument.ACCESS_KEY_HASH, accessKeyHash));
	}

	/// Gives the webhook with its old secret ID, and empty when it is gone. 1 operation of the database, so that each of
	/// 2 requests at the same time gets the secret ID that it replaced.
	Optional<WebhookDocument> replaceSignatureKeyId(String key, String secretId) {
		return documents.findAndModify(WebhookDocument.class, where(WebhookDocument.ID).is(key),
				new Update().set(WebhookDocument.SIGNATURE_KEY_ID, secretId));
	}

	/// 1 operation of the database, so that calls at the same time lose no count.
	void countRefused(String key, Instant at, CallRefusal refusal) {
		documents.update(WebhookDocument.class, where(WebhookDocument.ID).is(key),
				new Update().inc(WebhookDocument.REFUSED_COUNT, 1L)
					.set(WebhookDocument.LAST_REFUSED_AT, at)
					.set(WebhookDocument.LAST_REFUSED_CODE, refusal.code()));
	}

	/// False when the webhook is gone or off already.
	boolean switchOff(String key) {
		return documents.update(WebhookDocument.class,
				where(WebhookDocument.ID).is(key).and(WebhookDocument.ENABLED).is(true),
				new Update().set(WebhookDocument.ENABLED, false)) > 0;
	}

	Optional<WebhookDocument> delete(String key) {
		return documents.findAndDelete(WebhookDocument.class, where(WebhookDocument.ID).is(key));
	}

}
