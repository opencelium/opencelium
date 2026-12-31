package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class RunSplitValuesIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String SEND_TICKETS = "/tickets/bulk";

	private static final String NOTIFY = "/messages";

	private static final String REPORT = "/reports";

	private static final String IN_PARTS_OF_1 = "{ \"list\": \"$.tickets\", \"maxItems\": 1, \"onError\": \"continue\" }";

	private static final String EACH_VALUE = """
			{ "ids": "{#createTickets_1[*].rs.body.$.id}", "statuses": "{#createTickets_1[*].rs.status}",
			  "failed": "{#createTickets_1[*].failed}", "oneFailed": "{#createTickets_1.failed}",
			  "tickets": "{#createTickets_1[*].rq.body.$.tickets[0].id}" }""";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSplitValuesIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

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
		external.server().resetAll();
		for (int ticket = 1; ticket <= 3; ticket++) {
			answerTicket(ticket, okJson("{ \"id\": " + (9000 + ticket) + " }"));
		}
		external.server().stubFor(post(urlPathEqualTo(NOTIFY)).willReturn(okJson("{}")));
		external.server().stubFor(post(urlPathEqualTo(REPORT)).willReturn(okJson("{}")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void aLaterNodeGets3ValuesInTheOrderOfTheListWhenTheNodeSends3Requests() {
		answerTheTickets("One", "Two", "Three");

		Map<String, Object> run = run(IN_PARTS_OF_1, EACH_VALUE);

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertTheMessageIs("""
				{ "ids": [ 9001, 9002, 9003 ], "statuses": [ 200, 200, 200 ], "failed": [ false, false, false ],
				  "oneFailed": false, "tickets": [ 1, 2, 3 ] }""");
	}

	@Test
	void aLaterNodeGetsTheValuesOf1RequestWhenTheReferenceHasItsNumber() {
		answerTheTickets("One", "Two", "Three");

		Map<String, Object> run = run(IN_PARTS_OF_1, """
				{ "first": "{#createTickets_1[0].rs.body.$.id}", "last": "{#createTickets_1[-1].rs.body.$.id}",
				  "tickets": "{#createTickets_1[1].rq.body.$.tickets}", "text": "CI {#createTickets_1[1].rs.body.$.id}",
				  "number": { "$oc_expr": "length({#createTickets_1[*].rs.body.$.id})" } }""");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertTheMessageIs("""
				{ "first": 9001, "last": 9003, "tickets": [ { "id": 2, "title": "Two" } ], "text": "CI 9002",
				  "number": 3 }""");
	}

	@Test
	void aLaterNodeGetsNullForTheSecondRequestWhenItGetsATimeout() {
		answerTheTickets("One", "Two", "Three");
		answerTicket(2, okJson("{ \"id\": 9002 }").withFixedDelay(5000));

		Map<String, Object> run = run(IN_PARTS_OF_1 + ", \"timeoutSeconds\": 1", EACH_VALUE);

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).as("the error").containsEntry("code", "timeout").containsEntry("request", 1);
		assertTheMessageIs("""
				{ "ids": [ 9001, null, 9003 ], "statuses": [ 200, null, 200 ], "failed": [ false, true, false ],
				  "oneFailed": true, "tickets": [ 1, 2, 3 ] }""");
	}

	@Test
	void aLaterNodeGetsOnlyTheRequestsThatWentOutWhenTheSplitStopsAfterTheSecondOne() {
		answerTheTickets("One", "Two", "Three");
		answerTicket(2, okJson("{ \"reason\": \"No group\" }").withStatus(404));

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxItems\": 1, \"onError\": \"stop\" }", EACH_VALUE);

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertTheMessageIs("""
				{ "ids": [ 9001, null ], "statuses": [ 200, 404 ], "failed": [ false, true ], "oneFailed": true,
				  "tickets": [ 1, 2 ] }""");
	}

	/// The ticket that is too large counts as a request, so the third ticket is in request 2.
	@Test
	void aLaterNodeGetsNullForTheRequestOfATicketThatIsTooLarge() {
		answerTheTickets("One", "x".repeat(2000), "Three");

		Map<String, Object> run = run("{ \"list\": \"$.tickets\", \"maxBytes\": 1000, \"onError\": \"continue\" }",
				EACH_VALUE);

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).as("the error").containsEntry("code", "element-too-large");
		assertTheMessageIs("""
				{ "ids": [ 9001, null, 9003 ], "statuses": [ 200, null, 200 ], "failed": [ false, true, false ],
				  "oneFailed": true, "tickets": [ 1, null, 3 ] }""");
	}

	@Test
	void aLaterNodeGetsAnEmptyListWhenTheListIsEmptyAndNoRequestGoesOut() {
		answerTheTickets();

		Map<String, Object> run = run(IN_PARTS_OF_1, EACH_VALUE);

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertTheMessageIs("""
				{ "ids": [], "statuses": [], "failed": [], "oneFailed": false, "tickets": [] }""");
	}

	@Test
	void theRunFailsAtTheLaterNodeWhenTheReferenceHasTheNumberOfARequestThatTheNodeDidNotSend() {
		answerTheTickets("One", "Two", "Three");

		Map<String, Object> run = run(IN_PARTS_OF_1, "{ \"id\": \"{#createTickets_1[3].rs.body.$.id}\" }");

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "notify_1")
			.containsEntry("path", "/draft/nodes/notify_1/request/body/id")
			.containsEntry("code", "missing-value")
			.containsEntry("reason", "no-round");
		external.server().verify(0, postRequestedFor(urlPathEqualTo(NOTIFY)));
	}

	@Test
	void aLaterNodeGets1ListForEachRoundWhenTheDividedNodeIsInALoop() {
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "groups": [ { "tickets": [ { "id": 1 }, { "id": 2 } ] }, { "tickets": [] },
				              { "tickets": [ { "id": 3 } ] } ] }""")));
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", getTickets());
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#getTickets_1.rs.body.$.groups[*]}\" }");
		nodes.put("createTickets_1", createTickets(IN_PARTS_OF_1, "{#loop_1.item.$.tickets}"));
		nodes.put("notify_1", send(NOTIFY, "{ \"ids\": \"{#createTickets_1[*].rs.body.$.id}\" }"));
		nodes.put("sendReport_1", send(REPORT, """
				{ "ids": "{#createTickets_1[*][*].rs.body.$.id}", "last": "{#createTickets_1[0][-1].rs.body.$.id}",
				  "failed": "{#createTickets_1[*].failed}" }"""));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		((ObjectNode) workflow.get("draft")).set("order", JSON.readTree("""
				[ { "alias": "getTickets_1" },
				  { "alias": "loop_1", "body": [ { "alias": "createTickets_1" }, { "alias": "notify_1" } ] },
				  { "alias": "sendReport_1" } ]"""));

		Map<String, Object> run = start(workflow);

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(bodiesAt(NOTIFY)).as("the messages").containsExactly(JSON.readTree("{ \"ids\": [ 9001, 9002 ] }"),
				JSON.readTree("{ \"ids\": [] }"), JSON.readTree("{ \"ids\": [ 9003 ] }"));
		assertThat(bodiesAt(REPORT)).as("the reports").containsExactly(JSON.readTree("""
				{ "ids": [ [ 9001, 9002 ], [], [ 9003 ] ], "last": 9002, "failed": [ false, false, false ] }"""));
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("requests", Map.of("total", 3, "done", 3, "failed", 0));
	}

	/// The stub that comes last has priority, so a test can give another answer for a ticket.
	private static void answerTicket(int ticket, ResponseDefinitionBuilder response) {
		external.server()
			.stubFor(post(urlPathEqualTo(SEND_TICKETS))
				.withRequestBody(matchingJsonPath("$.tickets[0].id", equalTo(String.valueOf(ticket))))
				.willReturn(response));
	}

	private static void answerTheTickets(String... titles) {
		ObjectNode body = JSON.createObjectNode();
		ArrayNode tickets = body.putArray("tickets");
		IntStream.range(0, titles.length).forEach(i -> tickets.addObject().put("id", i + 1).put("title", titles[i]));
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson(body.toString())));
	}

	private Map<String, Object> run(String split, String bodyOfTheMessage) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", getTickets());
		nodes.put("createTickets_1", createTickets(split, "{#getTickets_1.rs.body.$.tickets}"));
		nodes.put("notify_1", send(NOTIFY, bodyOfTheMessage));
		return start(WorkflowFixture.withNodes(nodes));
	}

	private Map<String, Object> start(ObjectNode workflow) {
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);
	}

	private static String getTickets() {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + external.url() + "/tickets\" }";
	}

	private static String createTickets(String split, String list) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/tickets/bulk", "onError": "continue", "split": %s,
				  "request": { "body": { "tickets": "%s" } } }""".formatted(external.url(), split, list);
	}

	private static String send(String path, String body) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + external.url() + path
				+ "\", \"request\": { \"body\": " + body + " } }";
	}

	private static void assertTheMessageIs(String json) {
		assertThat(bodiesAt(NOTIFY)).as("the messages").containsExactly(JSON.readTree(json));
	}

	private static List<JsonNode> bodiesAt(String path) {
		return external.server()
			.findAll(postRequestedFor(urlPathEqualTo(path)))
			.stream()
			.map(request -> JSON.readTree(request.getBodyAsString()))
			.toList();
	}

}
