package io.opencelium.core.trigger.webhook;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.StoredGlobalVariables;

import static org.assertj.core.api.Assertions.assertThat;

/// An assertion about a signature key shows no value: the output of a test must not have a secret.
final class StoredSignatureKeys {

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	private final MongoTemplate mongo;

	private final StoredGlobalVariables storage;

	private StoredSignatureKeys(MongoTemplate mongo, StoredGlobalVariables storage) {
		this.mongo = mongo;
		this.storage = storage;
	}

	static StoredSignatureKeys startEmpty(MongoTemplate mongo, TenantRunner tenantRunner, SecretProvider secrets) {
		for (String collection : List.of(WEBHOOKS, WEBHOOK_TENANTS, StoredGlobalVariables.SECRETS_COLLECTION)) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
		return new StoredSignatureKeys(mongo, new StoredGlobalVariables(mongo, tenantRunner, secrets));
	}

	List<Document> webhooks() {
		return mongo.getCollection(WEBHOOKS).find().into(new ArrayList<>());
	}

	Document webhook(String key) {
		Document stored = mongo.getCollection(WEBHOOKS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored webhook").isNotNull();
		return stored;
	}

	Set<String> secretIds() {
		return storage.secretIds();
	}

	String secretIdOf(String key) {
		Document stored = webhook(key);
		List<String> named = secretIds().stream()
			.filter(secretId -> StoredGlobalVariables.names(stored, secretId))
			.toList();
		assertThat(named).as("the stored secrets that the webhook names").hasSize(1);
		return named.getFirst();
	}

	void assertTheOnlySecretIs(String key, String signatureKey) {
		String secretId = secretIdOf(key);
		assertThat(secretIds()).as("the secrets of the tenant").containsExactly(secretId);
		assertThat(storage.plaintextOf(secretId).equals(signatureKey)).as("the secret is the signature key").isTrue();
	}

	void assertIsInNoDocument(String signatureKey) {
		for (String collection : mongo.getCollectionNames()) {
			boolean found = mongo.getCollection(collection)
				.find()
				.into(new ArrayList<>())
				.stream()
				.anyMatch(document -> document.toJson().contains(signatureKey));
			assertThat(found).as("the signature key in the collection %s", collection).isFalse();
		}
	}

}
