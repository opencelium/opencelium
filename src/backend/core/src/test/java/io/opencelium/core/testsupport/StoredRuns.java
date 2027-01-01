package io.opencelium.core.testsupport;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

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

	private static final Pattern IN_A_LATER_STAGE = Pattern.compile("(from|coll|\\$unionWith)=" + COLLECTION + "\\b");

	private StoredRuns() {
	}

	/** The number of the stored run records of all tenants. */
	public static long count(MongoTemplate mongo) {
		return mongo.getCollection(COLLECTION).countDocuments();
	}

	/** The number of the stored run records of all tenants without an end: the runs that wait and the open runs. */
	public static long countWithoutAnEnd(MongoTemplate mongo) {
		return mongo.getCollection(COLLECTION)
			.countDocuments(new Document("state", new Document("$in", List.of("waiting", "running"))));
	}

	public static long countWithoutATurn(MongoTemplate mongo) {
		return mongo.getCollection(COLLECTION)
			.countDocuments(new Document("state", "waiting").append("turnAt", null));
	}

	/** Removes each stored run record of a run that waits for its turn, so that core starts none of them later. */
	public static void removeEachWithoutATurn(MongoTemplate mongo) {
		mongo.getCollection(COLLECTION).deleteMany(new Document("state", "waiting").append("turnAt", null));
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
		Document stored = find(mongo, run);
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

	/** The last sign of life in the run record, which must exist; {@code null} for a run record without one. */
	public static Instant signOfLifeOf(MongoTemplate mongo, String run) {
		Date signOfLife = find(mongo, run).getDate("signOfLife");
		return signOfLife == null ? null : signOfLife.toInstant();
	}

	/**
	 * Keeps a copy of the run record as a process leaves it that ends during the request of a node: the run is open, and no
	 * core instance has it. Its longest downtime is the default of 24 hours.
	 *
	 * @param run  the run ID of a run that ended
	 * @param node the alias of the node with the open request
	 * @param at   the start of this node and the last sign of life of the run
	 * @return the run ID of the copy
	 */
	public static String keepALostCopy(MongoTemplate mongo, String run, String node, Instant at) {
		String lost = UUID.randomUUID().toString().replace("-", "");
		Document copy = find(mongo, run);
		copy.append("_id", lost).append("state", "running").append("signOfLife", Date.from(at))
			.append("longestDowntimeEnd", Date.from(at.plus(Duration.ofHours(24)))).remove("endedAt");
		copy.get("nodes", Document.class)
			.append(node, new Document("state", "running").append("startedAt", Date.from(at)));
		mongo.getCollection(COLLECTION).insertOne(copy);
		return lost;
	}

	/**
	 * Keeps a copy of the run record as it is now, for a run that no core instance has. This is the run record that the
	 * process of the run leaves when it ends at this moment.
	 *
	 * @return the run ID of the copy
	 */
	public static String keepACopy(MongoTemplate mongo, String run) {
		String copy = UUID.randomUUID().toString().replace("-", "");
		mongo.getCollection(COLLECTION).insertOne(find(mongo, run).append("_id", copy));
		return copy;
	}

	/**
	 * Takes the run record away from its process, as a crash at this moment does: the run record stays as it is now, and no
	 * write of the process gets to it. The run record gets another run ID for this, so the first one is unknown then. Only 1
	 * run record exists at each time. So also a run record with a value that no second one can have stays possible.
	 *
	 * @return the run ID of the run without a process
	 */
	public static String loseTheProcessOf(MongoTemplate mongo, String run) {
		String lost = UUID.randomUUID().toString().replace("-", "");
		Document stored = mongo.getCollection(COLLECTION).findOneAndDelete(new Document("_id", run));
		assertThat(stored).as("the stored run record %s", run).isNotNull();
		mongo.getCollection(COLLECTION).insertOne(stored.append("_id", lost));
		return lost;
	}

	/**
	 * Keeps copies of the run record as it is now, each with a run ID of its own. No core instance started these runs.
	 *
	 * @param number the number of the copies, at least 1
	 */
	public static void keepCopies(MongoTemplate mongo, String run, int number) {
		Document stored = find(mongo, run);
		List<Document> copies = Stream
			.generate(() -> new Document(stored).append("_id", UUID.randomUUID().toString().replace("-", "")))
			.limit(number)
			.toList();
		mongo.getCollection(COLLECTION).insertMany(copies);
	}

	/** The newest run comes first into the database, so a read without a sort by the time gives a wrong last run. */
	public static String keepLaterRuns(MongoTemplate mongo, String run, int number) {
		Document stored = find(mongo, run);
		List<Document> newestFirst = IntStream.rangeClosed(1, number)
			.mapToObj(minutes -> laterBy(Duration.ofMinutes(minutes), stored)
				.append("_id", UUID.randomUUID().toString().replace("-", "")))
			.toList()
			.reversed();
		mongo.getCollection(COLLECTION).insertMany(newestFirst);
		return newestFirst.getFirst().getString("_id");
	}

	private static Document laterBy(Duration time, Document stored) {
		Document later = new Document();
		stored.forEach((field, value) -> later.append(field, switch (value) {
			case Date date -> Date.from(date.toInstant().plus(time));
			case Document fields -> laterBy(time, fields);
			case null, default -> value;
		}));
		return later;
	}

	/**
	 * MongoDB refuses each write of a run record while the rule is on, as when the database cannot keep it. The
	 * collection must exist.
	 */
	public static void refuseEachWrite(MongoTemplate mongo, boolean refuse) {
		Document rule = refuse ? new Document("neverThere", new Document("$exists", true)) : new Document();
		mongo.getDb().runCommand(new Document("collMod", COLLECTION).append("validator", rule));
	}

	/**
	 * The timers of core also read the run records, but without a key of a trigger. An aggregation of another
	 * collection has the run records only in a later stage, and the profiler counts them there too.
	 */
	public static long examinedDuring(MongoTemplate mongo, Runnable request, List<String> triggers) {
		mongo.getCollection("system.profile").drop();
		mongo.getDb().runCommand(new Document("profile", 2));
		try {
			request.run();
		}
		finally {
			mongo.getDb().runCommand(new Document("profile", 0));
		}
		String runs = mongo.getDb().getName() + "." + COLLECTION;
		List<Document> reads = mongo.getCollection("system.profile")
			.find(new Document("docsExamined", new Document("$exists", true)))
			.into(new ArrayList<>())
			.stream()
			.filter(operation -> operation.getString("ns").equals(runs)
					? triggers.stream().anyMatch(operation.toString()::contains)
					: IN_A_LATER_STAGE.matcher(operation.toString()).find())
			.toList();
		assertThat(reads).as("the recorded reads of the run records").isNotEmpty();
		return reads.stream().mapToLong(read -> read.get("docsExamined", Number.class).longValue()).sum();
	}

	/** The stored run record, which must exist: a test reads it when no response shows the run. */
	public static Document find(MongoTemplate mongo, String run) {
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", run)).first();
		assertThat(stored).as("the stored run record %s", run).isNotNull();
		return stored;
	}

}
