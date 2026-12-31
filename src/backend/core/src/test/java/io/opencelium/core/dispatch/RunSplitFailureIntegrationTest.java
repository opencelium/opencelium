package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The node `getTickets_1` reads the tickets, `createTickets_1` sends them in parts, and `notify_1` is the next entry.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunSplitFailureIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String SEND_TICKETS = "/tickets/bulk";

	private static final String NOTIFY = "/messages";

	private static final String LOGIN = "/oauth/token";

	/// A part of each title. No run record must show it.
	private static final String TITLE = "Broken printer";

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSplitFailureIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void answerEachRequestAndLogIn() {
		external.release();
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 9001 }")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@ParameterizedTest(name = "split.onError {0} and onError {1}")
	@CsvSource({ "stop, stop, 2, failed", "continue, stop, 3, failed", "continue, continue, 3, completed",
			"stop, continue, 2, completed" })
	void theFieldOfTheSplitDecidesOnTheThirdRequestAndTheFieldOfTheNodeOnTheRunWhenTheSecondRequestFails(
			String ofTheSplit, String ofTheNode, int requests, String state) {
		answerTheTickets(titles(3));
		answerTheParts(200, 500, 200);

		Map<String, Object> run = run(
				"{ \"list\": \"$.tickets\", \"maxItems\": 1, \"onError\": \"" + ofTheSplit + "\" }", ofTheNode);

		assertThat(run).as("the run record").containsEntry("state", state);
		assertThat(idsOfTheParts()).as("the tickets at the external system")
			.isEqualTo(IntStream.rangeClosed(1, requests).mapToObj(List::of).toList());
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "createTickets_1")
			.containsEntry("path", "/draft/nodes/createTickets_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 500)
			.containsEntry("request", 1)
			.doesNotContainKey("element");
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsOnlyKeys("state", "startedAt", "endedAt", "requests")
			.containsEntry("state", "failed")
			.containsEntry("requests", Map.of("total", 3, "done", requests - 1, "failed", 1));
		boolean continues = state.equals("completed");
		assertThat(nodesOf(run).get("notify_1")).as("the next entry").containsEntry("state",
				continues ? "done" : "not-started");
		external.server().verify(continues ? 1 : 0, postRequestedFor(urlPathEqualTo(NOTIFY)));
		assertThat(run.toString()).as("the run record").doesNotContain(TITLE);
	}

	@Test
	void theRunRecordHasTheNumbersOfTheRequestsWhenEachRequestSucceeds() {
		answerTheTickets(titles(5));

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxItems\": 2 }", "stop");

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsOnlyKeys("state", "startedAt", "endedAt", "requests")
			.containsEntry("state", "done")
			.containsEntry("requests", Map.of("total", 3, "done", 3, "failed", 0));
		assertThat(nodesOf(run).get("getTickets_1")).as("a node with 1 request")
			.containsEntry("statusCode", 200)
			.doesNotContainKey("requests");
	}

	/// 4 of the 20 tickets are before the large one, and all other tickets fit into 1 request.
	@Test
	void theOtherTicketsGoOutAndTheErrorHasTheNumberOfTheTicketWhenTheFifthTicketIsTooLarge() {
		List<String> titles = IntStream.rangeClosed(1, 20)
			.mapToObj(id -> id == 5 ? TITLE + "x".repeat(2000) : TITLE)
			.toList();
		answerTheTickets(titles);

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxBytes\": 1000, \"onError\": \"continue\" }",
				"continue");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(idsOfTheParts()).containsExactly(numbers(1, 4), numbers(6, 20));
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "createTickets_1")
			.containsEntry("code", "element-too-large")
			.containsEntry("request", 1)
			.containsEntry("element", 4)
			.doesNotContainKey("statusCode");
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("state", "failed")
			.containsEntry("requests", Map.of("total", 3, "done", 2, "failed", 1));
		assertThat(run.toString()).as("the run record").doesNotContain(TITLE);
	}

	@Test
	void noBodyIsLargerThanTheLimitWhenTheTicketsNeedMoreThan1Request() {
		answerTheTickets(IntStream.rangeClosed(1, 30).mapToObj(id -> "Grüße \\" + "x".repeat(id)).toList());

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxItems\": 100, \"maxBytes\": 1000 }", "stop");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(idsOfTheParts().stream().flatMap(List::stream)).as("the tickets")
			.containsExactlyElementsOf(numbers(1, 30));
		assertThat(external.server().findAll(postRequestedFor(urlPathEqualTo(SEND_TICKETS)))).as("the requests")
			.hasSizeGreaterThan(1)
			.allSatisfy(request -> assertThat(request.getBody().length).isLessThanOrEqualTo(1000));
	}

	@Test
	void eachErrorHasTheNumberOfItsRequestWhen2RequestsFail() {
		answerTheTickets(titles(3));
		answerTheParts(404, 200, 500);

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxItems\": 1, \"onError\": \"continue\" }", "stop");

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(run)).as("the errors")
			.extracting(error -> error.get("alias"), error -> error.get("statusCode"), error -> error.get("request"))
			.containsExactly(tuple("createTickets_1", 404, 0), tuple("createTickets_1", 500, 2));
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("requests", Map.of("total", 3, "done", 1, "failed", 2));
	}

	@ParameterizedTest(name = "split.onError {0}")
	@ValueSource(strings = { "stop", "continue" })
	void theErrorHasTheStepAndNoRequestGoesOutWhenTheLoginOfAnOperationNodeFails(String onError) {
		answerTheTickets(titles(3));
		external.server().stubFor(post(urlPathEqualTo(LOGIN)).willReturn(okJson("{}").withStatus(403)));

		Map<String, Object> run = start(make("""
				{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "POST",
				  "url": "{url}/tickets/bulk", "split": { "list": "$.tickets", "maxItems": 1, "onError": "%s" },
				  "request": { "header": { "Authorization": "Bearer {accessToken}" },
				               "body": { "tickets": "{#getTickets_1.rs.body.$.tickets}" } } }"""
			.formatted(makeAConnectorWithALogin(), onError)));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "createTickets_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 403)
			.containsEntry("step", "login")
			.containsEntry("request", 0);
		assertThat(idsOfTheParts()).isEmpty();
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("state", "failed")
			.containsEntry("requests", Map.of("total", 3, "done", 0, "failed", 1));
	}

	@Test
	void theNodeHasTheNumberOfItsRepeatsWhenARequestFailsAfterItsLastTry() {
		answerTheTickets(titles(3));
		answerTheParts(200, 500, 500);

		Map<String, Object> run = run("""
				{ "list": "$.tickets", "maxItems": 1 }, "retry": { "maxAttempts": 2, "delaySeconds": 1 }""", "stop");

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(idsOfTheParts()).containsExactly(List.of(1), List.of(2), List.of(2));
		assertThat(singleErrorOf(run)).as("the error").containsEntry("statusCode", 500).containsEntry("request", 1);
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("state", "failed")
			.containsEntry("repeats", 1)
			.containsEntry("requests", Map.of("total", 3, "done", 1, "failed", 1));
	}

	@ParameterizedTest(name = "the second request gets {0} and split.onError {1}")
	@CsvSource({ "500, continue, true", "500, stop, true", "200, continue, false" })
	void aLaterNodeReadsIfARequestFailedWhenTheReferenceSelectsNoRequest(int statusCode, String onError,
			boolean failed) {
		answerTheTickets(titles(3));
		answerTheParts(200, statusCode, 200);

		Map<String, Object> run = runWithAReaderOfFailed(
				"{ \"list\": \"$.tickets\", \"maxItems\": 1, \"onError\": \"" + onError + "\" }");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertTheMessageHas(failed);
		assertThat(nodesOf(run).get("if_1")).as("the IF").containsEntry("branch", failed ? "then" : "else");
	}

	@Test
	void aLaterNodeReadsTrueWhenTheOnlyTicketIsTooLargeAndNoRequestGoesOut() {
		answerTheTickets(List.of(TITLE + "x".repeat(2000)));

		Map<String, Object> run = runWithAReaderOfFailed("{ \"list\": \"$.tickets\", \"maxBytes\": 1000 }");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).as("the error").containsEntry("code", "element-too-large");
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("state", "failed")
			.containsEntry("requests", Map.of("total", 1, "done", 0, "failed", 1));
		assertThat(idsOfTheParts()).isEmpty();
		assertTheMessageHas(true);
	}

	@Test
	void aLaterNodeReadsFalseWhenTheListIsEmptyAndNoRequestGoesOut() {
		answerTheTickets(List.of());

		Map<String, Object> run = runWithAReaderOfFailed("{ \"list\": \"$.tickets\", \"maxItems\": 1 }");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("state", "done")
			.containsEntry("requests", Map.of("total", 0, "done", 0, "failed", 0));
		assertTheMessageHas(false);
	}

	@Test
	void theRunIsStoppedAndTheNodeIsFailedWhenTheUserStopsTheRunDuringARequestThatFails() {
		Map<String, Object> run = runWithAStopDuringTheFirstRequest(500,
				"{ \"list\": \"$.tickets\", \"maxItems\": 1, \"onError\": \"continue\" }");

		assertThat(run).as("the run record").containsEntry("state", "stopped");
		assertThat(idsOfTheParts()).containsExactly(List.of(1));
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "createTickets_1")
			.containsEntry("statusCode", 500)
			.containsEntry("request", 0);
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("state", "failed")
			.containsEntry("requests", Map.of("total", 3, "done", 0, "failed", 1));
		assertThat(nodesOf(run)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
	}

	@Test
	void theStoppedNodeHasTheNumbersOfItsRequestsWhenTheUserStopsTheRunDuringARequestThatSucceeds() {
		Map<String, Object> run = runWithAStopDuringTheFirstRequest(200,
				"{ \"list\": \"$.tickets\", \"maxItems\": 1 }");

		assertThat(run).as("the run record").containsEntry("state", "stopped").containsEntry("errors", List.of());
		assertThat(idsOfTheParts()).containsExactly(List.of(1));
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("state", "stopped")
			.containsEntry("requests", Map.of("total", 3, "done", 1, "failed", 0));
	}

	@Test
	void theRunRecordHasTheSumOfAllRoundsWhenTheDividedNodeIsInALoop() {
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "groups": [ { "tickets": [ { "id": 1 }, { "id": 2 } ] }, { "tickets": [ { "id": 3 } ] } ] }""")));
		external.server().stubFor(post(urlPathEqualTo(SEND_TICKETS)).withRequestBody(equalToJson("""
				{ "tickets": [ { "id": 2 } ] }""")).willReturn(okJson("{}").withStatus(404)));
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", getTickets());
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#getTickets_1.rs.body.$.groups[*]}\" }");
		nodes.put("createTickets_1", """
				{ "type": "request", "method": "POST", "url": "%s/tickets/bulk", "onError": "continue",
				  "split": { "list": "$.tickets", "maxItems": 1, "onError": "continue" },
				  "request": { "body": { "tickets": "{#loop_1.item.$.tickets}" } } }""".formatted(external.url()));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		((ObjectNode) workflow.get("draft")).set("order", JSON.readTree("""
				[ { "alias": "getTickets_1" },
				  { "alias": "loop_1", "body": [ { "alias": "createTickets_1" } ] } ]"""));

		Map<String, Object> run = start(make(workflow));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("state", "failed")
			.containsEntry("executions", Map.of("running", 0, "done", 1, "failed", 1, "stopped", 0))
			.containsEntry("requests", Map.of("total", 3, "done", 2, "failed", 1));
		assertThat(singleErrorOf(run)).as("the error").containsEntry("round", List.of(0)).containsEntry("request", 1);
	}

	/// The engine has the limits of the field a second time.
	@ParameterizedTest(name = "maxBytes {0}")
	@ValueSource(ints = { 1000, 100000000 })
	void theRunIsCompletedWhenTheNodeHasTheLowestOrTheHighestLimitThatASaveAccepts(int maxBytes) {
		answerTheTickets(titles(3));

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxBytes\": " + maxBytes + " }", "stop");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(idsOfTheParts()).containsExactly(numbers(1, 3));
	}

	/// A save refuses each of these values, so the test changes the stored workflow.
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("valuesThatNoSaveAccepts")
	void theRunFailsWithInternalErrorBeforeItsFirstRequestWhenTheStoredSplitHasAValueThatNoSaveAccepts(String field,
			Object value) {
		answerTheTickets(titles(3));
		String workflow = make(createTickets("{ \"list\": \"$.tickets\", \"maxBytes\": 1000, \"onError\": \"stop\" }",
				"stop"));
		StoredWorkflows.setField(mongo, workflow, "nodes.createTickets_1.split",
				new Document("list", "$.tickets").append(field, value));

		Map<String, Object> run = start(workflow);

		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes",
					Map.of("getTickets_1", NOT_STARTED, "createTickets_1", NOT_STARTED, "notify_1", NOT_STARTED));
		assertThat(singleErrorOf(run)).as("the error").containsEntry("code", "internal-error");
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	static Stream<Arguments> valuesThatNoSaveAccepts() {
		return Stream.of(arguments("maxBytes", 999), arguments("maxBytes", 100000001), arguments("onError", "skip"),
				arguments("onError", true));
	}

	private static List<String> titles(int number) {
		return IntStream.rangeClosed(1, number).mapToObj(_ -> TITLE).toList();
	}

	private static void answerTheTickets(List<String> titles) {
		ObjectNode body = JSON.createObjectNode();
		ArrayNode tickets = body.putArray("tickets");
		for (int i = 0; i < titles.size(); i++) {
			tickets.addObject().put("id", i + 1).put("title", titles.get(i));
		}
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson(body.toString())));
	}

	private static void answerTheParts(int... statusCodes) {
		String before = Scenario.STARTED;
		for (int i = 0; i < statusCodes.length; i++) {
			String after = "after the answer " + i;
			external.server()
				.stubFor(post(urlPathEqualTo(SEND_TICKETS)).inScenario("parts")
					.whenScenarioStateIs(before)
					.willSetStateTo(after)
					.willReturn(okJson("{}").withStatus(statusCodes[i])));
			before = after;
		}
	}

	private Map<String, Object> run(String split, String onError) {
		return start(make(createTickets(split, onError)));
	}

	private Map<String, Object> runWithAStopDuringTheFirstRequest(int statusCode, String split) {
		answerTheTickets(titles(3));
		answerTheParts(statusCode, 200, 200);
		String workflow = make(createTickets(split, "continue"));
		external.holdAnswersTo(SEND_TICKETS);

		String run = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
		await().atMost(Duration.ofSeconds(15)).until(() -> !partsOfTheList().isEmpty());
		assertThat(RunRequests.stop(mvc, owner.sessionJwt(), run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		external.release();
		return RunRequests.awaitTheEnd(mvc, run);
	}

	/// The IF and the node `notify_1` read `failed` of the divided node.
	private Map<String, Object> runWithAReaderOfFailed(String split) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", getTickets());
		nodes.put("createTickets_1", createTickets(split, "continue"));
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": \"{#createTickets_1.failed}\" }");
		nodes.put("notify_1", """
				{ "type": "request", "method": "POST", "url": "%s/messages",
				  "request": { "body": { "failed": "{#createTickets_1.failed}" } } }""".formatted(external.url()));
		return start(make(WorkflowFixture.withNodes(nodes)));
	}

	private static void assertTheMessageHas(boolean failed) {
		external.server().verify(1, postRequestedFor(urlPathEqualTo(NOTIFY))
			.withRequestBody(equalToJson("{ \"failed\": " + failed + " }")));
	}

	private Map<String, Object> start(String workflow) {
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);
	}

	private static String getTickets() {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + external.url() + "/tickets\" }";
	}

	private static String createTickets(String split, String onError) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/tickets/bulk", "onError": "%s", "split": %s,
				  "request": { "body": { "tickets": "{#getTickets_1.rs.body.$.tickets}" } } }"""
			.formatted(external.url(), onError, split);
	}

	private String make(String createTickets) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", getTickets());
		nodes.put("createTickets_1", createTickets);
		nodes.put("notify_1",
				"{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + external.url() + "/messages\" }");
		return make(WorkflowFixture.withNodes(nodes));
	}

	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	private String makeAConnectorWithALogin() {
		String invoker = InvokerChanges.upload(mvc, owner, "token-desk.xml", InvokerFiles.tokenDesk("{url}" + LOGIN));
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk", invoker, Map.of("url", external.url(), "clientSecret", "Secret-" + UUID.randomUUID()))
			.toString()));
	}

	private static List<Integer> numbers(int first, int last) {
		return IntStream.rangeClosed(first, last).boxed().toList();
	}

	private static List<List<Integer>> idsOfTheParts() {
		return partsOfTheList().stream()
			.map(body -> body.at("/tickets").valueStream().map(ticket -> ticket.at("/id").asInt()).toList())
			.toList();
	}

	private static List<JsonNode> partsOfTheList() {
		return external.server()
			.findAll(postRequestedFor(urlPathEqualTo(SEND_TICKETS)))
			.stream()
			.map(request -> JSON.readTree(request.getBodyAsString()))
			.toList();
	}

}
