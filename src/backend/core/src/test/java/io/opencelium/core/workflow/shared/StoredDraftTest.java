package io.opencelium.core.workflow.shared;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import org.bson.BsonDocument;
import org.bson.BsonDocumentReader;
import org.bson.Document;
import org.bson.codecs.DecoderContext;
import org.bson.codecs.DocumentCodec;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The stored form of a draft has 3 parts: the nodes, the order and the layout. Each key and each value of a part has
 * the form that {@code StoredJson} gives it, at each depth, and the draft of a stored form has the key and the value of
 * the body again. Core keeps the draft as built, so the order of the keys comes back too. An empty layout stays, and a
 * draft without a layout gets none.
 * <p>
 * The drafts of the tests come from the JSON reader of a workflow. Before a test reads a stored form, the form goes
 * through BSON, as MongoDB keeps it and gives it back. The text of a stored form shows no value, because a value can be
 * a credential and a log line can show the text.
 */
class StoredDraftTest {

	@Test
	void ofGivesTheNodesTheOrderAndTheLayoutWhenTheDraftHasNoReservedKey() {
		StoredDraft stored = StoredDraft.of(draft("""
				{ "nodes": { "loop_1": { "type": "loop", "items": "{#webhook.body.$.list}", "concurrency": 10 },
				             "parallel_1": { "type": "parallel" } },
				  "order": [ { "alias": "loop_1", "body": [ { "alias": "parallel_1", "branches": [ [], [] ] } ] } ],
				  "layout": { "loop_1": { "x": 80, "y": 120 } } }
				"""));

		assertThat(bsonOf(stored)).isEqualTo(BsonDocument.parse("""
				{ "nodes": { "loop_1": { "type": "loop", "items": "{#webhook.body.$.list}", "concurrency": 10 },
				             "parallel_1": { "type": "parallel" } },
				  "order": [ { "alias": "loop_1", "body": [ { "alias": "parallel_1", "branches": [ [], [] ] } ] } ],
				  "layout": { "loop_1": { "x": 80, "y": 120 } } }
				"""));
	}

	/** In the nodes, the reserved keys and the decimal are in an object in a list of the body of a request. */
	@Test
	void ofGivesTheStoredFormOfEachKeyAndNumberWhenTheNodesAndTheLayoutHaveReservedKeysAndDecimals() {
		StoredDraft stored = StoredDraft.of(draft("""
				{ "nodes": { "request_1": { "type": "request", "request": {
				    "query": { "$filter": "open" }, "body": [ [ { "$set": { "_class": 1.50 } } ] ] } } },
				  "order": [ { "alias": "request_1" } ],
				  "layout": { "request_1": { "points": [ { "$x": 80.50 } ] } } }
				"""));

		assertThat(bsonOf(stored)).isEqualTo(BsonDocument.parse("""
				{ "nodes": { "request_1": { "type": "request", "request": {
				    "query": { "%$filter": "open" },
				    "body": [ [ { "%$set": { "%_class": { "$numberDecimal": "1.50" } } } ] ] } } },
				  "order": [ { "alias": "request_1" } ],
				  "layout": { "request_1": { "points": [ { "%$x": { "$numberDecimal": "80.50" } } ] } } }
				"""));
	}

	@Test
	void toDraftGivesEachKeyAndNumberOfTheBodyWhenTheStoredNodesAndTheStoredLayoutHaveReservedKeysAndDecimals() {
		Document body = new Document("%$set", Decimal128.parse("1.50")).append("a.b", 5);
		StoredDraft stored = new StoredDraft(
				new Document("request_1",
						new Document("type", "request").append("request", new Document("body", body))),
				List.of(new Document("alias", "request_1")),
				new Document("request_1",
						new Document("points", List.of(new Document("%$x", Decimal128.parse("80.50"))))));

		Map<String, Object> draft = stored.toDraft();

		assertThat(draft).containsOnlyKeys("nodes", "order", "layout")
			.containsEntry("nodes", Map.of("request_1", Map.of("type", "request", "request",
					Map.of("body", Map.of("$set", new BigDecimal("1.50"), "a.b", 5)))))
			.containsEntry("order", List.of(Map.of("alias", "request_1")))
			.containsEntry("layout",
					Map.of("request_1", Map.of("points", List.of(Map.of("$x", new BigDecimal("80.50"))))));
	}

	@Test
	void toDraftGivesTheSameDraftWhenTheNodesAndTheLayoutHaveEachJsonType() {
		Map<String, Object> draft = draft("""
				{ "nodes": {
				    "request_1": { "type": "request", "method": "POST", "url": "https://api.example.com", "request": {
				      "query": {}, "body": { "text": "", "yes": true, "no": false, "none": null, "small": 7,
				        "large": 3000000000, "price": 1.50, "list": [ null, [], {}, [ { "$id": 1 } ] ] } } },
				    "if_1": { "type": "if", "condition": "{#webhook.body.$.a} == 1" } },
				  "order": [ { "alias": "request_1" }, { "alias": "if_1", "then": [], "else": [] } ],
				  "layout": { "request_1": { "x": 80, "y": 120.50, "$note": "", "open": true, "colour": null,
				      "points": [ {}, [], { "_class": 1 } ] }, "if_1": {} } }
				""");

		assertThat(readBack(StoredDraft.of(draft)).toDraft()).isEqualTo(draft);
	}

	@Test
	void toDraftGivesTheKeysInTheOrderOfTheBodyWhenTheyAreNotInAlphabeticalOrder() {
		Map<String, Object> draft = draftWithBody("{ \"z\": 1, \"$a\": 2, \"m\": 3, \"b\": 4 }");

		Map<String, Object> read = readBack(StoredDraft.of(draft)).toDraft();

		Map<String, Object> body = JsonPath.read(read, "$.nodes.request_1.request.body");
		assertThat(body.keySet()).as("the keys of the body").containsExactly("z", "$a", "m", "b");
	}

	@Test
	void toDraftGivesAnEmptyLayoutWhenTheLayoutOfTheDraftIsEmpty() {
		Map<String, Object> draft = draft("""
				{ "nodes": { "parallel_1": { "type": "parallel" } },
				  "order": [ { "alias": "parallel_1", "branches": [ [], [] ] } ], "layout": {} }
				""");

		assertThat(readBack(StoredDraft.of(draft)).toDraft()).containsEntry("layout", Map.of());
	}

	@Test
	void toDraftGivesNoLayoutWhenTheDraftHasNone() {
		StoredDraft stored = StoredDraft.of(draftWithBody("{}"));

		assertThat(stored.layout()).as("the stored layout").isNull();
		assertThat(stored.toDraft()).containsOnlyKeys("nodes", "order");
	}

	@Test
	void toStringShowsNoValueWhenTheNodesAndTheLayoutHaveValues() {
		String value = "Key-" + UUID.randomUUID();
		StoredDraft stored = new StoredDraft(
				new Document("request_1", new Document("request", new Document("header",
						new Document("X-Api-Key", value)))),
				List.of(new Document("alias", "request_1")),
				new Document("request_1", new Document("note", value)));

		assertThat(stored.toString()).as("the text of the stored form").doesNotContain(value);
	}

	/**
	 * A document of the database has 16 MB or less, where 1 MB is 1,048,576 bytes. The other fields of a workflow, for
	 * example the ACL entries of later shares, need 1 MB of it.
	 */
	@Test
	void fitsIntoADocumentGivesFalseWhenTheDraftLeavesLessThan1MegabyteForTheOtherFields() {
		assertThat(withATextOf(15 * 1024 * 1024 - 1_000).fitsIntoADocument(List.of()))
			.as("a draft that leaves more than 1 MB")
			.isTrue();
		assertThat(withATextOf(15 * 1024 * 1024).fitsIntoADocument(List.of())).as("a draft that leaves less than 1 MB")
			.isFalse();
	}

	/** The draft leaves some hundred bytes free, and the 100 names need more than 10,000 bytes. */
	@Test
	void fitsIntoADocumentGivesFalseWhenOnlyTheNamesOfTheGlobalVariablesNeedTooMuchSpace() {
		StoredDraft stored = withATextOf(15 * 1024 * 1024 - 1_000);
		List<String> names = IntStream.range(0, 100).mapToObj(number -> "n".repeat(97) + (100 + number)).toList();

		assertThat(stored.fitsIntoADocument(List.of())).as("the draft without a name").isTrue();
		assertThat(stored.fitsIntoADocument(names)).as("the draft with 100 long names").isFalse();
	}

	/**
	 * A template file can bring thousands of places, each with an invoker name. The draft leaves some hundred bytes free,
	 * and the 100 places need more than 10,000 bytes.
	 */
	@Test
	void fitsIntoADocumentGivesFalseWhenOnlyTheFieldsNextToTheDraftNeedTooMuchSpace() {
		StoredDraft stored = withATextOf(15 * 1024 * 1024 - 1_000);
		List<Document> places = IntStream.range(0, 100)
			.mapToObj(number -> new Document("name", "place_" + number).append("invoker", "n".repeat(100)))
			.toList();

		assertThat(stored.fitsIntoADocument(new Document("places", List.of()))).as("the draft without a place").isTrue();
		assertThat(stored.fitsIntoADocument(new Document("places", places))).as("the draft with 100 places").isFalse();
	}

	/** A stored draft with 1 node that holds a text of this number of bytes. */
	private static StoredDraft withATextOf(int bytes) {
		return new StoredDraft(new Document("request_1", new Document("body", "a".repeat(bytes))),
				List.of(new Document("alias", "request_1")), null);
	}

	/** The draft of a workflow with the node {@code request_1}, a raw request with the JSON text as its body. */
	private static Map<String, Object> draftWithBody(String body) {
		return draft("""
				{ "nodes": { "request_1": { "type": "request", "request": { "body": BODY } } },
				  "order": [ { "alias": "request_1" } ] }
				""".replace("BODY", body));
	}

	/** The draft as the JSON reader of a workflow gives it. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> draft(String json) {
		WorkflowBody body = WorkflowBody.parse(("{ \"draft\": " + json + " }").getBytes(UTF_8)).orElseThrow();
		return (Map<String, Object>) body.fields().get("draft");
	}

	/** The parts of the stored form as the MongoDB driver writes them; no field for a part that is {@code null}. */
	private static BsonDocument bsonOf(StoredDraft stored) {
		Document parts = new Document("nodes", stored.nodes()).append("order", stored.order());
		if (stored.layout() != null) {
			parts.append("layout", stored.layout());
		}
		return parts.toBsonDocument();
	}

	/** The stored form after a write to BSON and a read from BSON, with the types that the MongoDB driver gives. */
	private static StoredDraft readBack(StoredDraft stored) {
		Document read = new DocumentCodec().decode(new BsonDocumentReader(bsonOf(stored)),
				DecoderContext.builder().build());
		return new StoredDraft(read.get("nodes", Document.class), read.getList("order", Document.class),
				read.get("layout", Document.class));
	}

}
