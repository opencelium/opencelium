package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOfAFailed;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;

@MongoIntegrationTest
@AutoConfigureMockMvc
class RunSplitElementIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String SEND_TICKETS = "/tickets/bulk";

	private static final String TICKETS = """
			{ "result": [ { "id": 1, "title": "Router", "state": "open" }, { "id": 2, "state": "new" },
			              { "id": 3, "title": "Printer", "state": "open" } ] }""";

	private static final String THE_LOOP = """
			[ { "alias": "getTickets_1" }, { "alias": "loop_1", "body": [ { "alias": "createCI_1" } ] },
			  { "alias": "createTickets_1" } ]""";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSplitElementIntegrationTest.class, () -> dataDir);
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
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson(TICKETS)));
		external.server().stubFor(post(urlPathEqualTo(SEND_TICKETS)).willReturn(okJson("{}")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void theNodeSends1ElementForEachTicketWhenATitleCanBeMissing() {
		Map<String, Object> run = run("""
				{ "id": "{#getTickets_1.rs.body.$.result[*].id}", "kind": "incident",
				  "title": "{#getTickets_1.rs.body.$.result[*].title?}" }""");

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createTickets_1")).as("the divided node")
			.containsEntry("requests", Map.of("total", 2, "done", 2, "failed", 0));
		assertThat(ticketsAtTheExternalSystem()).containsExactly(JSON.readTree("""
				[ { "id": 1, "kind": "incident", "title": "Router" }, { "id": 2, "kind": "incident", "title": null } ]"""),
				JSON.readTree("[ { \"id\": 3, \"kind\": \"incident\", \"title\": \"Printer\" } ]"));
	}

	@Test
	void theRunNamesTheTicketAndSendsNoneWhenTheSecondTicketHasNoTitle() {
		Map<String, Object> run = run("""
				{ "id": "{#getTickets_1.rs.body.$.result[*].id}", "title": "{#getTickets_1.rs.body.$.result[*].title}" }""");

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "createTickets_1")
			.containsEntry("path", "/draft/nodes/createTickets_1/request/body/tickets/0/title")
			.containsEntry("code", "missing-value")
			.containsEntry("reason", "no-place")
			.containsEntry("element", 1);
		assertThat(ticketsAtTheExternalSystem()).isEmpty();
	}

	@Test
	void theNodeSendsASingleValueForEachSelectedTicketWhenTheReferenceHasAFilter() {
		Map<String, Object> run = run("\"{#getTickets_1.rs.body.$.result[?(@.state == 'open')].title}\"");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(ticketsAtTheExternalSystem()).containsExactly(JSON.readTree("[ \"Router\", \"Printer\" ]"));
	}

	/// The script engine of the application runs the script.
	@Test
	void theNodeSends1ResultForEachTicketWhenTheElementFormHasAnExpressionAndAScript() {
		Map<String, Object> run = run("""
				{ "title": { "$oc_expr": "{#getTickets_1.rs.body.$.result[*].title?} orElse 'none'" },
				  "key": { "$oc_script": { "inputs": { "id": "{#getTickets_1.rs.body.$.result[*].id}" },
				                           "code": "return 'T-' + id;" } } }""");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(ticketsAtTheExternalSystem()).containsExactly(
				JSON.readTree("[ { \"title\": \"Router\", \"key\": \"T-1\" }, { \"title\": \"none\", \"key\": \"T-2\" } ]"),
				JSON.readTree("[ { \"title\": \"Printer\", \"key\": \"T-3\" } ]"));
	}

	@Test
	void theNodeSendsNoElementForTheSecondRoundWhenItsNodeFails() {
		answerCI(1, okJson("{ \"id\": 9001 }"));
		answerCI(2, okJson("{ \"id\": 9002 }").withStatus(422));
		answerCI(3, okJson("{ \"id\": 9003 }"));

		Map<String, Object> run = runAfterTheLoop();

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).as("the error").containsEntry("alias", "createCI_1")
			.containsEntry("code", "status-code");
		assertThat(ticketsAtTheExternalSystem())
			.containsExactly(JSON.readTree("[ { \"ci\": 9001, \"status\": 200 }, { \"ci\": 9003, \"status\": 200 } ]"));
	}

	/// The failed first round gives no element, so the third round gives the second element of the list.
	@Test
	void theRunNamesTheElementOfTheListAndSendsNoneWhenTheFirstRoundFailsAndTheThirdHasNoId() {
		answerCI(1, okJson("{ \"id\": 9001 }").withStatus(422));
		answerCI(2, okJson("{ \"id\": 9002 }"));
		answerCI(3, okJson("{}"));

		Map<String, Object> run = runAfterTheLoop();

		assertThat(errorsOfAFailed(run)).as("the errors of the divided node")
			.filteredOn(error -> error.get("alias").equals("createTickets_1"))
			.singleElement(as(MAP))
			.containsEntry("path", "/draft/nodes/createTickets_1/request/body/tickets/0/ci")
			.containsEntry("code", "missing-value")
			.containsEntry("reason", "no-place")
			.containsEntry("element", 1);
		assertThat(ticketsAtTheExternalSystem()).isEmpty();
	}

	private static void answerCI(int ticket, ResponseDefinitionBuilder response) {
		external.server().stubFor(post(urlPathEqualTo("/objects/" + ticket)).willReturn(response));
	}

	private Map<String, Object> run(String entry) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", getTickets());
		nodes.put("createTickets_1", createTickets(entry));
		return start(WorkflowFixture.withNodes(nodes));
	}

	private Map<String, Object> runAfterTheLoop() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", getTickets());
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#getTickets_1.rs.body.$.result[*]}\" }");
		nodes.put("createCI_1", """
				{ "type": "request", "method": "POST", "url": "%s/objects/:ticket", "onError": "continue",
				  "request": { "path": { "ticket": "{#loop_1.item.$.id}" } } }""".formatted(external.url()));
		nodes.put("createTickets_1",
				createTickets("{ \"ci\": \"{#createCI_1[*].rs.body.$.id}\", \"status\": \"{#createCI_1[*].rs.status}\" }"));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		((ObjectNode) workflow.get("draft")).set("order", JSON.readTree(THE_LOOP));
		return start(workflow);
	}

	private Map<String, Object> start(ObjectNode workflow) {
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);
	}

	private static String getTickets() {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + external.url() + "/tickets\" }";
	}

	private static String createTickets(String entry) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/tickets/bulk",
				  "split": { "list": "$.tickets", "maxItems": 2 }, "request": { "body": { "tickets": [ %s ] } } }"""
			.formatted(external.url(), entry);
	}

	private static List<JsonNode> ticketsAtTheExternalSystem() {
		return external.server()
			.findAll(postRequestedFor(urlPathEqualTo(SEND_TICKETS)))
			.stream()
			.map(request -> JSON.readTree(request.getBodyAsString()).get("tickets"))
			.toList();
	}

}
