package io.opencelium.core.invoker.store;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

/**
 * The list of the invokers shortens long texts, because the check of an invoker file limits neither the description nor
 * the tags, and the full texts of many invokers together would fill the memory of core. A description has its first
 * 1,000 characters and then {@code …}. The tags are the first 50 tags, with the first 100 characters of each. A shorter
 * text stays as it is, and the read of 1 invoker gives the full texts.
 * <p>
 * The database makes the short texts and counts the operations: the profiler of the database shows that neither its
 * answer nor its sort holds the large parts of an invoker. The default admin of the setup lists, because it can use both
 * lists: its own invokers, and with {@code all=true} each invoker of the tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerListLargeTextsIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The collection in which the profiler of the database keeps its entries. */
	private static final String PROFILE = "system.profile";

	private static final String ELLIPSIS = "…";

	/** 1 character outside the 16-bit range of a Java {@code char}. */
	private static final String WIDE_CHARACTER = "\uD83D\uDE80";

	/** Far below the size of each large part, and far above the size of 1 item of the list. */
	private static final int SMALL_BYTES = 10_000;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerListLargeTextsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private String adminJwt;

	@BeforeEach
	void removeEachInvokerAndLogIn() {
		mongo.getCollection(COLLECTION).deleteMany(new Document());
		adminJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
	}

	@ParameterizedTest(name = "all={0}")
	@ValueSource(booleans = { false, true })
	void listShortensTheDescriptionAndTheTagsWhenTheyAreLongAndTheReadGivesTheFullTexts(boolean all) {
		String description = "d".repeat(1_000) + "end";
		List<String> tags = new ArrayList<>(List.of("t".repeat(101)));
		IntStream.range(1, 51).forEach(number -> tags.add("tag-" + number));
		String key = upload(withDescriptionAndTags(description, tags));

		Map<String, Object> item = theItemOf(list(all));

		assertThat(item).containsEntry("description", "d".repeat(1_000) + ELLIPSIS);
		List<String> listedTags = new ArrayList<>(tags.subList(0, 50));
		listedTags.set(0, "t".repeat(100));
		assertThat(item).containsEntry("tags", listedTags).containsEntry("operations", 2);
		String invoker = LoginRequests.bodyOf(InvokerRequests.read(mvc, adminJwt, key));
		assertThat(JsonPath.<String>read(invoker, "$.description")).as("the description of the read")
			.isEqualTo(description);
		assertThat(JsonPath.<List<String>>read(invoker, "$.tags")).as("the tags of the read").isEqualTo(tags);
	}

	/** A character outside the 16-bit range counts as 1 character, and the list never cuts it in 2 parts. */
	@ParameterizedTest(name = "[{index}] a text of the character {0}")
	@ValueSource(strings = { "x", "ü", WIDE_CHARACTER })
	void listCountsCharactersWhenTheTextsAreAtTheLimitsOrAbove(String character) {
		String atTheLimit = character.repeat(1_000);
		List<String> tagsAtTheLimit = Collections.nCopies(50, character.repeat(100));
		upload(withDescriptionAndTags(atTheLimit, tagsAtTheLimit));
		assertThat(theItemOf(list(false))).as("the item at the limits").containsEntry("description", atTheLimit)
			.containsEntry("tags", tagsAtTheLimit);
		mongo.getCollection(COLLECTION).deleteMany(new Document());
		upload(withDescriptionAndTags(character.repeat(1_001), List.of(character.repeat(101))));

		Map<String, Object> item = theItemOf(list(false));

		assertThat(item).as("the item above the limits").containsEntry("description", atTheLimit + ELLIPSIS)
			.containsEntry("tags", List.of(character.repeat(100)));
	}

	@ParameterizedTest(name = "{argumentSetName}, all={1}")
	@MethodSource("largeInvokers")
	void listReadsAndSortsNoLargePartWhenAnInvokerIsLarge(String file, boolean all, int operations) {
		upload(file);
		assertThat(mongo.getCollection(COLLECTION).aggregate(List.of(new Document("$project",
				new Document("size", new Document("$bsonSize", "$$ROOT"))))).first().getInteger("size"))
			.as("the size of the stored invoker").isGreaterThan(10 * SMALL_BYTES);

		List<MvcTestResult> lists = new ArrayList<>();
		List<Document> profile = profileOf(() -> lists.add(list(all)));

		assertThat(theItemOf(lists.get(0))).containsEntry("operations", operations);
		assertThat(profile).as("the reads of the invokers").isNotEmpty()
			.allSatisfy(read -> {
				assertThat(read.getInteger("responseLength")).as("the bytes of the answer").isLessThan(SMALL_BYTES);
				assertThat(sortedBytes(read)).as("the bytes in the sort").isLessThan(SMALL_BYTES);
			});
	}

	/**
	 * The control of the test above: a server that names the bytes of a sort in another way would hide a large sort
	 * from it.
	 */
	@Test
	void profilerShowsTheBytesOfTheSortWhenAReadSortsWholeInvokers() {
		upload(withDescriptionAndTags("d".repeat(200_000), List.of()));

		List<Document> profile = profileOf(() -> mongo.getCollection(COLLECTION).find()
			.sort(new Document("description", 1)).into(new ArrayList<>()));

		assertThat(profile).as("the reads of the invokers").singleElement()
			.satisfies(read -> assertThat(sortedBytes(read)).as("the bytes in the sort").isGreaterThan(200_000));
	}

	static Stream<Arguments> largeInvokers() {
		String description = withDescriptionAndTags("d".repeat(200_000), List.of());
		String tags = withDescriptionAndTags("short", Collections.nCopies(20_000, "a"));
		String operations = withMoreOperations(2_000);
		return Stream.of(false, true)
			.flatMap(all -> Stream.of(argumentSet("a long description", description, all, 2),
					argumentSet("many tags", tags, all, 2),
					argumentSet("many operations", operations, all, 2_002)));
	}

	private MvcTestResult list(boolean all) {
		return all ? InvokerRequests.listWithQuery(mvc, adminJwt, InvokerRequests.ALL_QUERY)
				: InvokerRequests.list(mvc, adminJwt);
	}

	private String upload(String file) {
		return InvokerRequests.keysOf(InvokerRequests.upload(mvc, adminJwt, InvokerRequests.xmlFile("desk.xml", file)))
			.get(0);
	}

	private static Map<String, Object> theItemOf(MvcTestResult list) {
		assertThat(list).as("the list").hasStatusOk();
		List<Map<String, Object>> items = JsonPath.read(LoginRequests.bodyOf(list), "$");
		assertThat(items).as("the items of the list").hasSize(1);
		return items.get(0);
	}

	/** Runs the step with the profiler of the database, and gives the entry of each read of the invokers. */
	private List<Document> profileOf(Runnable step) {
		MongoDatabase database = mongo.getDb();
		database.getCollection(PROFILE).drop();
		database.runCommand(new Document("profile", 2));
		try {
			step.run();
		}
		finally {
			database.runCommand(new Document("profile", 0));
		}
		return database.getCollection(PROFILE)
			.find(new Document("ns", database.getName() + "." + COLLECTION))
			.into(new ArrayList<>());
	}

	/** The bytes that each sort of the entry held together, from the execution of the query at each depth. */
	private static long sortedBytes(Object part) {
		return switch (part) {
			case Map<?, ?> fields -> fields.entrySet().stream()
				.mapToLong(field -> field.getKey().equals("totalDataSizeSorted")
						&& field.getValue() instanceof Number bytes ? bytes.longValue() : sortedBytes(field.getValue()))
				.sum();
			case List<?> values -> values.stream().mapToLong(InvokerListLargeTextsIntegrationTest::sortedBytes).sum();
			case null, default -> 0;
		};
	}

	/** The example file, which has 2 operations, with the description and the tags after its invoker name. */
	private static String withDescriptionAndTags(String description, List<String> tags) {
		String added = tags.stream().map(tag -> "<tag>" + tag + "</tag>")
			.collect(Collectors.joining("", "</name><description>" + description + "</description><tags>", "</tags>"));
		return replaced("</name>", added);
	}

	/** The example file with this number of operations after its own 2. */
	private static String withMoreOperations(int number) {
		return replaced("</operations>", IntStream.range(0, number)
			.mapToObj(index -> "<operation id=\"more-" + index + "\" name=\"More\"><request method=\"GET\""
					+ " url=\"{url}/more\"/><responses><response status=\"200\"/></responses></operation>")
			.collect(Collectors.joining("", "", "</operations>")));
	}

	private static String replaced(String part, String replacement) {
		String file = InvokerFiles.example();
		assertThat(file).as("the example file").containsOnlyOnce(part);
		return file.replace(part, replacement);
	}

}
