package io.opencelium.core.testsupport;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.bson.types.Binary;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Puts a stored connector, or a secret that it names, in a state that no request gives, and finds the ID of such a
 * secret, the document of a connector, its accepted addresses and the names of its global variables.
 * Each method uses the document in the collection {@code connectors} or in {@value StoredGlobalVariables#SECRETS_COLLECTION}
 * directly, without the tenant limit.
 */
public final class StoredConnectors {

	private static final String CONNECTORS = "connectors";

	private static final String GLOBAL_VARIABLES = "globalVariables";

	private static final String CIPHERTEXT = "ciphertext";

	private static final Map<String, Set<String>> FIELDS_WITHOUT_VALUE_IDS = Map.of("test",
			Set.of("status", "testedAt", "reason", "statusCode", "step", "message", "invokerRevision"), "session",
			Set.of("invokerRevision", "values"));

	private StoredConnectors() {
	}

	/**
	 * Gives the connector an owner that no OpenCelium user has, as after a make that ran at the same time as the delete
	 * of the OpenCelium user. The revision number and each other field stay as they are.
	 *
	 * @param key the connector key of a stored connector
	 */
	public static void setMissingOwner(MongoTemplate mongo, String key) {
		UpdateResult update = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", key),
					new Document("$set", new Document("owner", new ObjectId().toHexString())));
		assertThat(update.getModifiedCount()).as("the connectors with a missing owner").isEqualTo(1);
	}

	/**
	 * Moves the connector, which must be in the tenant {@code self-host-tenant}, to another tenant. The owner and each
	 * other field stay as they are.
	 *
	 * @param key the connector key of a stored connector
	 */
	public static void moveToAnotherTenant(MongoTemplate mongo, String key) {
		UpdateResult update = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", key).append("tenantId", "self-host-tenant"),
					new Document("$set", new Document("tenantId", "another-tenant")));
		assertThat(update.getModifiedCount()).as("the connectors in another tenant").isEqualTo(1);
	}

	/** Sets a field in the document of the connector, which must not have the value already. */
	public static void setField(MongoTemplate mongo, String key, String field, Object value) {
		UpdateResult update = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)));
		assertThat(update.getModifiedCount()).as("the connectors with a new field %s", field).isEqualTo(1);
	}

	/** The stored text of the item, which must not have a secret of the connector. */
	public static String textOf(MongoTemplate mongo, String key, String item) {
		List<Document> values = connector(mongo, key).getList("values", Document.class)
			.stream()
			.filter(value -> item.equals(value.getString("item")))
			.toList();
		assertThat(values).as("the stored values of the item %s", item).hasSize(1);
		assertThat(values.getFirst().getString("secretId")).as("the secret ID of the item %s", item).isNull();
		return values.getFirst().getString("text");
	}

	/** The ID of the secret that holds the value of the item. The secret storage must keep this value. */
	public static String secretIdOf(MongoTemplate mongo, String key, String item) {
		List<String> ids = connector(mongo, key).getList("values", Document.class)
			.stream()
			.filter(value -> item.equals(value.getString("item")))
			.map(value -> value.getString("secretId"))
			.toList();
		assertThat(ids).as("the secret ID of the item %s", item).hasSize(1).doesNotContainNull();
		return ids.getFirst();
	}

	/** The ID of the secret that holds the proxy password of the connector, which must have its own proxy with one. */
	public static String proxySecretIdOf(MongoTemplate mongo, String key) {
		String id = connector(mongo, key).getEmbedded(List.of("proxy", "passwordSecretId"), String.class);
		assertThat(id).as("the secret ID of the proxy password").isNotNull();
		return id;
	}

	/** Changes 1 byte of the stored ciphertext, so that the secret does not decrypt. */
	public static void damageSecret(MongoTemplate mongo, String secretId) {
		Document stored = mongo.getCollection(StoredGlobalVariables.SECRETS_COLLECTION)
			.find(new Document("_id", secretId))
			.first();
		assertThat(stored).as("the stored secret").isNotNull();
		byte[] ciphertext = stored.get(CIPHERTEXT, Binary.class).getData();
		ciphertext[0] ^= 1;
		UpdateResult update = mongo.getCollection(StoredGlobalVariables.SECRETS_COLLECTION)
			.updateOne(new Document("_id", secretId), new Document("$set", new Document(CIPHERTEXT, ciphertext)));
		assertThat(update.getModifiedCount()).as("the damaged secrets").isEqualTo(1);
	}

	/** Removes the secret, which must exist. The connector still names it. */
	public static void removeSecret(MongoTemplate mongo, String secretId) {
		long removed = mongo.getCollection(StoredGlobalVariables.SECRETS_COLLECTION)
			.deleteOne(new Document("_id", secretId))
			.getDeletedCount();
		assertThat(removed).as("the removed secrets").isEqualTo(1);
	}

	public static List<String> addressesOf(MongoTemplate mongo, String key) {
		return connector(mongo, key).getList("addresses", String.class);
	}

	public static void removeTheUrlFingerprints(MongoTemplate mongo, String key) {
		UpdateResult update = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", key), new Document("$unset", new Document("urlFingerprints", "")));
		assertThat(update.getModifiedCount()).as("the connectors that lost their fingerprints").isEqualTo(1);
	}

	public static List<String> globalVariablesOf(MongoTemplate mongo, String key) {
		return connector(mongo, key).getList(GLOBAL_VARIABLES, String.class, List.of());
	}

	public static void removeTheFieldForTheGlobalVariables(MongoTemplate mongo, String key) {
		UpdateResult update = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", key), new Document("$unset", new Document(GLOBAL_VARIABLES, "")));
		assertThat(update.getMatchedCount()).as("the connectors without the field").isEqualTo(1);
	}

	/**
	 * The stored test result and the stored connector session, if any, are then as a version of core without the value
	 * IDs wrote them.
	 */
	public static void removeTheValueIds(MongoTemplate mongo, String key) {
		Document stored = connector(mongo, key);
		Document older = new Document();
		FIELDS_WITHOUT_VALUE_IDS.forEach((part, fields) -> {
			Document kept = stored.get(part, Document.class);
			if (kept != null) {
				kept.keySet().retainAll(fields);
				older.append(part, kept);
			}
		});
		UpdateResult update = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", key), new Document("$set", older));
		assertThat(update.getMatchedCount()).as("the connectors without value IDs").isEqualTo(1);
	}

	public static Document connector(MongoTemplate mongo, String key) {
		Document stored = mongo.getCollection(CONNECTORS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored connector %s", key).isNotNull();
		return stored;
	}

}
