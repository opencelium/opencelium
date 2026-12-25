package io.opencelium.core.testsupport;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the database of a test holds for the runs. A test counts or removes the run records, and puts a stored run record
 * in a state that no request gives. Each method uses the collection {@value #COLLECTION} directly, without the tenant
 * limit. The document ID of a run record is its run ID.
 */
public final class StoredRuns {

	public static final String COLLECTION = "runs";

	private StoredRuns() {
	}

	/** The number of the stored run records of all tenants. */
	public static long count(MongoTemplate mongo) {
		return mongo.getCollection(COLLECTION).countDocuments();
	}

	/** Removes each stored run record. */
	public static void removeEach(MongoTemplate mongo) {
		mongo.getCollection(COLLECTION).deleteMany(new Document());
	}

	/** Removes the run record, which must exist, so that the run ID is then unknown. */
	public static void remove(MongoTemplate mongo, String run) {
		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", run)).getDeletedCount();
		assertThat(removed).as("the removed run records").isEqualTo(1L);
	}

	/** Moves the run record, which must be in the tenant {@code self-host-tenant}, to another tenant. */
	public static void moveToAnotherTenant(MongoTemplate mongo, String run) {
		long moved = mongo.getCollection(COLLECTION)
			.updateOne(new Document("_id", run).append("tenantId", "self-host-tenant"),
					new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount();
		assertThat(moved).as("the run records in another tenant").isEqualTo(1L);
	}

	/**
	 * Writes a text in place of each time of the run record, which must exist and hold a time. Core then finds the
	 * document, and it cannot read it.
	 */
	public static void damageTheTimes(MongoTemplate mongo, String run) {
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", run)).first();
		assertThat(stored).as("the stored run record %s", run).isNotNull();
		List<String> times = stored.entrySet().stream()
			.filter(field -> field.getValue() instanceof Date)
			.map(Map.Entry::getKey)
			.toList();
		assertThat(times).as("the times of the stored run record").isNotEmpty();
		Document texts = new Document();
		times.forEach(field -> texts.append(field, "no time"));
		long changed = mongo.getCollection(COLLECTION)
			.updateOne(new Document("_id", run), new Document("$set", texts))
			.getModifiedCount();
		assertThat(changed).as("the damaged run records").isEqualTo(1L);
	}

	/**
	 * MongoDB refuses each write of a run record while the rule is on, as when the database cannot keep it. The
	 * collection must exist.
	 */
	public static void refuseEachWrite(MongoTemplate mongo, boolean refuse) {
		Document rule = refuse ? new Document("neverThere", new Document("$exists", true)) : new Document();
		mongo.getDb().runCommand(new Document("collMod", COLLECTION).append("validator", rule));
	}

}
