package io.opencelium.core.testsupport;

import java.util.ArrayList;
import java.util.List;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/// The collection of the application itself, without the tenant limit. The document ID is the run ID.
public final class StoredStartData {

	public static final String COLLECTION = "run_start_data";

	private StoredStartData() {
	}

	public static List<String> runs(MongoTemplate mongo) {
		return mongo.getCollection(COLLECTION).find().map(stored -> stored.getString("_id")).into(new ArrayList<>());
	}

	public static Document find(MongoTemplate mongo, String run) {
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", run)).first();
		assertThat(stored).as("the stored start data of the run %s", run).isNotNull();
		return stored;
	}

	/// As after the end time of the start data. The start data must exist.
	public static void remove(MongoTemplate mongo, String run) {
		assertThat(mongo.getCollection(COLLECTION).deleteOne(new Document("_id", run)).getDeletedCount())
			.as("the removed start data").isEqualTo(1L);
	}

	/// Each field except the document ID comes from the start data of the other run. Both must exist.
	public static void replaceWithACopyOf(MongoTemplate mongo, String otherRun, String run) {
		Document copy = find(mongo, otherRun).append("_id", run);
		assertThat(mongo.getCollection(COLLECTION).replaceOne(new Document("_id", run), copy).getModifiedCount())
			.as("the replaced start data").isEqualTo(1L);
	}

	public static void removeEach(MongoTemplate mongo) {
		mongo.getCollection(COLLECTION).deleteMany(new Document());
	}

}
