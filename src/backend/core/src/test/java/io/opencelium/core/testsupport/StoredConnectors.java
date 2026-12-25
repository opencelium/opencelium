package io.opencelium.core.testsupport;

import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Puts a stored connector in a state that no request gives. Each method writes the document in the collection
 * {@code connectors} directly.
 */
public final class StoredConnectors {

	private static final String CONNECTORS = "connectors";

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

}
