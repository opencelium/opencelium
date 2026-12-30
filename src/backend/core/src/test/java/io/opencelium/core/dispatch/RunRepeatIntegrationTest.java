package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The waits are real here, so no wait is longer than some seconds.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunRepeatIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static final String THREE_TRIES = "{ \"maxAttempts\": 3, \"delaySeconds\": 1 }";

	private static final String A_NEW_ID = "{ \"$oc_script\": { \"code\": \"return 'id-' + Math.random();\" } }";

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	/// Not `RFC_1123_DATE_TIME`: it writes a day below 10 with 1 digit, and a date of HTTP always has 2.
	private static final DateTimeFormatter HTTP_DATE = DateTimeFormatter
		.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.ENGLISH)
		.withZone(ZoneOffset.UTC);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunRepeatIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void answerEachRequest() {
		external.server().resetAll();
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(created()));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(okJson("{}")));
	}

	/// The 2 nodes have the same script. The other ID of the later node shows that a second run of it gives another ID.
	@Test
	void readGivesDoneWith1RepeatOfTheSameRequestWhenOnlyTheFirstTryGets503() {
		answerTheFirstRequestWith503To(OBJECTS);

		Map<String, Object> run = run(createCIAndNotify(THREE_TRIES, ""));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createCI_1")).as("the node with a repeat")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 201)
			.containsEntry("repeats", 1);
		assertThat(nodesOf(run).get("notify_1")).as("the node without a repeat")
			.containsEntry("state", "done")
			.doesNotContainKey("repeats");
		List<LoggedRequest> requests = requestsTo(OBJECTS);
		assertThat(requests).as("the requests").hasSize(2);
		assertThat(timeBetween(requests, 0, 1)).as("the wait").isGreaterThanOrEqualTo(Duration.ofSeconds(1));
		String requestId = requests.getFirst().getHeader("X-Request-Id");
		assertThat(requestsTo(MESSAGES)).extracting(request -> request.getHeader("X-Request-Id"))
			.as("the ID of the later node")
			.singleElement(InstanceOfAssertFactories.STRING)
			.startsWith("id-")
			.isNotEqualTo(requestId);
		assertThat(requests.getLast().getHeader("X-Request-Id")).as("the ID of the repeat")
			.startsWith("id-")
			.isEqualTo(requestId);
		assertThat(requests).extracting(LoggedRequest::getBodyAsString).as("the body of each request")
			.containsOnly(requests.getFirst().getBodyAsString());
	}

	@Test
	void readGivesDoneAfterTheTimeOfRetryAfterWhenTheFirstTryGets429() {
		answerTheFirstRequestTo(OBJECTS, limited("3"));

		Map<String, Object> run = run(createCIAndNotify("{ \"maxAttempts\": 2, \"delaySeconds\": 10 }", ""));

		List<LoggedRequest> requests = requestsTo(OBJECTS);
		assertThat(requests).as("the requests").hasSize(2);
		assertThat(timeBetween(requests, 0, 1)).as("the wait")
			.isBetween(Duration.ofSeconds(3), Duration.ofSeconds(9));
		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createCI_1")).as("the node with a repeat")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 201)
			.containsEntry("repeats", 1);
	}

	/// The time until the date gets shorter until the first request goes out, so only the date is a lower limit. The timer
	/// of a wait can be some milliseconds ahead of the system clock.
	@Test
	void readGivesDoneAfterTheDateOfRetryAfterWhenTheFirstTryGets429() {
		String workflow = make(createCIAndNotify("{ \"maxAttempts\": 2, \"delaySeconds\": 12 }", ""));
		Instant date = Instant.now().plusSeconds(5).truncatedTo(ChronoUnit.SECONDS);
		answerTheFirstRequestTo(OBJECTS, limited(HTTP_DATE.format(date)));

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow);

		List<LoggedRequest> requests = requestsTo(OBJECTS);
		assertThat(requests).as("the requests").hasSize(2);
		assertThat(timeBetween(requests, 0, 1)).as("the wait").isLessThan(Duration.ofSeconds(10));
		assertThat(requests.getLast().getLoggedDate().toInstant()).as("the time of the second request")
			.isAfter(date.minusMillis(100));
		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createCI_1")).as("the node with a repeat").containsEntry("repeats", 1);
	}

	@Test
	void readGivesTheFailedNodeAndNoStartOfTheNextOneWhenEachOf3TriesGets503() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(busy()));

		Map<String, Object> run = run(createCIAndNotify(THREE_TRIES, ""));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertTheNodeFailedAfter3Requests(run);
		assertThat(nodesOf(run).get("notify_1")).as("the next node").isEqualTo(NOT_STARTED);
	}

	@Test
	void readGivesTheFailedNodeAndTheNextNodeStartsWhenEachOf3TriesGets503AndTheNodeHasContinue() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(busy()));

		Map<String, Object> run = run(createCIAndNotify(THREE_TRIES, "\"onError\": \"continue\", "));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertTheNodeFailedAfter3Requests(run);
		assertThat(nodesOf(run).get("notify_1")).as("the next node").containsEntry("state", "done");
	}

	private static void assertTheNodeFailedAfter3Requests(Map<String, Object> run) {
		Map<String, Object> node = nodesOf(run).get("createCI_1");
		assertThat(node).as("the node").containsEntry("state", "failed")
			.containsEntry("statusCode", 503)
			.containsEntry("repeats", 2);
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "createCI_1")
			.containsEntry("path", "/draft/nodes/createCI_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 503);
		assertThat(singleErrorOf(run).get("message")).asString().as("the number of the tries")
			.containsPattern("\\b3\\b");
		List<LoggedRequest> requests = requestsTo(OBJECTS);
		assertThat(requests).as("the requests").hasSize(3);
		assertThat(timeBetween(requests, 0, 1)).as("the first wait").isGreaterThanOrEqualTo(Duration.ofSeconds(1));
		assertThat(timeBetween(requests, 1, 2)).as("the second wait").isGreaterThanOrEqualTo(Duration.ofSeconds(2));
	}

	@Test
	void readGivesTheSumOfTheRepeatsOfEachRoundWhenTheNodeIsInALoop() {
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "result": [ { "id": 1, "title": "Printer" }, { "id": 2, "title": "Screen" }, { "id": 3, "title": "Mouse" } ] }
				""")));
		external.server().stubFor(post(urlPathEqualTo("/reports")).willReturn(okJson("{}")));
		for (int ticket = 1; ticket <= 3; ticket++) {
			external.server().stubFor(post(urlPathEqualTo(OBJECTS + "/" + ticket)).willReturn(created()));
		}
		answerTheFirstRequestWith503To(OBJECTS + "/1");
		answerTheFirstRequestWith503To(OBJECTS + "/3");
		ObjectNode workflow = WorkflowFixture.withALoop();
		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).set("retry", JSON.readTree(THREE_TRIES));

		Map<String, Object> run = run(workflow);

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createCI_1")).as("the node in the LOOP")
			.containsEntry("state", "done")
			.containsEntry("executions", Map.of("running", 0, "done", 3, "failed", 0, "stopped", 0))
			.containsEntry("repeats", 2);
	}

	/// The engine has the limits of the 2 fields a second time.
	@Test
	void readGivesTheCompletedRunWhenTheNodesHaveTheLowestAndTheHighestRetryThatASaveAccepts() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("notify_1", sendMessage("\"retry\": { \"maxAttempts\": 2, \"delaySeconds\": 1 }, "));
		nodes.put("notify_2", sendMessage("\"retry\": { \"maxAttempts\": 10, \"delaySeconds\": 300 }, "));

		Map<String, Object> run = run(WorkflowFixture.withNodes(nodes));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(nodesOf(run).values()).as("the nodes")
			.allSatisfy(node -> assertThat(node).containsEntry("state", "done").doesNotContainKey("repeats"));
	}

	/// A save refuses each of these values, so the test changes the stored workflow.
	@ParameterizedTest(name = "{1} at {0}")
	@MethodSource("valuesThatNoSaveAccepts")
	void readGivesInternalErrorAndNoRequestGoesOutWhenTheStoredRetryIsOneThatNoSaveAccepts(String alias, Document retry) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("notify_1", sendMessage(""));
		nodes.put("notify_2", sendMessage(""));
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": \"1 == 1\" }");
		String workflow = make(WorkflowFixture.withNodes(nodes));
		StoredWorkflows.setField(mongo, workflow, "nodes." + alias + ".retry", retry);

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow);

		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes", Map.of("notify_1", NOT_STARTED, "notify_2", NOT_STARTED, "if_1", NOT_STARTED));
		assertThat(errorsOf(run)).as("the errors").singleElement()
			.satisfies(error -> assertThat(error).containsEntry("code", "internal-error"));
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	static Stream<Arguments> valuesThatNoSaveAccepts() {
		return Stream.of(arguments("notify_2", new Document("maxAttempts", 11).append("delaySeconds", 5)),
				arguments("notify_2", new Document("maxAttempts", 3).append("delaySeconds", 301)),
				arguments("notify_2", new Document("maxAttempts", 3)),
				arguments("if_1", new Document("maxAttempts", 3).append("delaySeconds", 5)));
	}

	private static void answerTheFirstRequestWith503To(String path) {
		answerTheFirstRequestTo(path, busy());
	}

	private static void answerTheFirstRequestTo(String path, ResponseDefinitionBuilder response) {
		external.server().stubFor(post(urlPathEqualTo(path)).inScenario(path)
			.whenScenarioStateIs(Scenario.STARTED)
			.willSetStateTo("free")
			.willReturn(response));
	}

	private static ResponseDefinitionBuilder busy() {
		return okJson("{ \"error\": \"busy\" }").withStatus(503);
	}

	private static ResponseDefinitionBuilder limited(String retryAfter) {
		return okJson("{ \"error\": \"too many requests\" }").withStatus(429).withHeader("Retry-After", retryAfter);
	}

	private static ResponseDefinitionBuilder created() {
		return okJson("{ \"id\": 9001 }").withStatus(201);
	}

	private static List<LoggedRequest> requestsTo(String path) {
		return external.server()
			.findAll(anyRequestedFor(urlPathEqualTo(path)))
			.stream()
			.sorted(Comparator.comparing(LoggedRequest::getLoggedDate))
			.toList();
	}

	private static Duration timeBetween(List<LoggedRequest> requests, int first, int second) {
		return Duration.between(requests.get(first).getLoggedDate().toInstant(),
				requests.get(second).getLoggedDate().toInstant());
	}

	private static ObjectNode createCIAndNotify(String retry, String moreFields) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("createCI_1", """
				{ "type": "request", "method": "POST", "url": "%s/objects", %s "retry": %s,
				  "request": { "header": { "X-Request-Id": %s }, "body": { "name": "srv-1" } } }""".formatted(external.url(),
				moreFields, retry, A_NEW_ID));
		nodes.put("notify_1", sendMessage("\"request\": { \"header\": { \"X-Request-Id\": %s } }, ".formatted(A_NEW_ID)));
		return WorkflowFixture.withNodes(nodes);
	}

	private static String sendMessage(String moreFields) {
		return "{ \"type\": \"request\", %s \"method\": \"POST\", \"url\": \"%s/messages\" }".formatted(moreFields,
				external.url());
	}

	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	private Map<String, Object> run(ObjectNode workflow) {
		String key = make(workflow);
		return RunRequests.startAndAwaitTheEnd(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);
	}

}
