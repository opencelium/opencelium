package io.opencelium.core.testsupport;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the database of a test holds for the workflows. A test reads the document of a workflow, and puts a stored
 * workflow in a state that no request gives. Each method uses the collection {@value #COLLECTION} directly, without the
 * tenant limit.
 */
public final class StoredWorkflows {

	public static final String COLLECTION = "workflows";

	private StoredWorkflows() {
	}

	/** The document of the workflow, which must exist: the workflow key is the document ID. */
	public static Document workflow(MongoTemplate mongo, String key) {
		Document stored = findWorkflow(mongo, key);
		assertThat(stored).as("the stored workflow %s", key).isNotNull();
		return stored;
	}

	/** @return the document of the workflow; {@code null} when no document has the key */
	public static Document findWorkflow(MongoTemplate mongo, String key) {
		return mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
	}

	public static long countOf(MongoTemplate mongo, LoggedInUser owner) {
		return mongo.getCollection(COLLECTION).countDocuments(new Document("owner", owner.userId()));
	}

	/** Sets a field in the document of the workflow, which must exist and must not have the value already. */
	public static void setField(MongoTemplate mongo, String key, String field, Object value) {
		long changed = mongo.getCollection(COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the stored workflows with the new value of %s", field).isEqualTo(1L);
	}

	/** Removes a field from the document of the workflow, which must exist and must have the field. */
	public static void removeField(MongoTemplate mongo, String key, String field) {
		long changed = mongo.getCollection(COLLECTION)
			.updateOne(new Document("_id", key), new Document("$unset", new Document(field, "")))
			.getModifiedCount();
		assertThat(changed).as("the stored workflows without the field %s", field).isEqualTo(1L);
	}

	/**
	 * Gives the workflow an owner that no OpenCelium user has, as after a make that ran at the same time as the delete
	 * of the OpenCelium user. The revision number and each other field stay as they are.
	 */
	public static void setMissingOwner(MongoTemplate mongo, String key) {
		setField(mongo, key, "owner", new ObjectId().toHexString());
	}

}
