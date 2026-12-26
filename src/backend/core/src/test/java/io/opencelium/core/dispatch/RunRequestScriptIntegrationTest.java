package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run executes a script that gives a value of a request, or the full URL of a node.
 * <ul>
 * <li>The external system gets the result, with its JSON type in a JSON body. A later node reads the same result from the
 * request of the node, so the script runs only 1 time.</li>
 * <li>A script as the URL of an {@code operation} node sends the request to the address of the connector. For each other
 * address, the run fails with {@code new-address}.</li>
 * <li>A script that stops with an error fails the run with {@code script-failed}. The error has the full place of the
 * script, the line and the error name.</li>
 * </ul>
 * After such an error, the external system gets no request of the node, and no later node starts. The run record and the
 * application log hold no value of the script.
 * <p>
 * The script engine of the application runs each script. Each workflow starts with a raw request for a ticket, whose
 * values the scripts read. An OpenCelium user owns the connector and the workflow and starts it, and the default admin of
 * the setup reads the run record after the end of the run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunRequestScriptIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String TICKET = "/ticket";

	private static final String MESSAGES = "/messages";

	private static final String REPORTS = "/reports";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunRequestScriptIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	private final String apiKey = "Secret-" + UUID.randomUUID();

	private final String title = "Title-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheExternalSystemAndLogIn() {
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 9001 }")));
		external.server().stubFor(get(urlPathEqualTo(TICKET)).willReturn(okJson("""
				{ "id": 4711, "title": "%s", "steps": [ { "id": 1, "open": true }, { "id": 2, "open": false },
				                                        { "id": 3, "open": true } ] }""".formatted(title))));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void theExternalSystemGetsEachResultWithItsJsonTypeWhenScriptsGiveValuesOfARequest(CapturedOutput output) {
		Map<String, Object> run = run("getTicket_1", getTicket(), "notify_1", postTo(MESSAGES, """
				{ "query": { "ids": { "$oc_script": {
				    "inputs": { "steps": "{#getTicket_1.rs.body.$.steps}" },
				    "code": "return steps.map(step => step.id);" } } },
				  "header": { "X-Ticket": { "$oc_script": {
				    "inputs": { "id": "{#getTicket_1.rs.body.$.id}" }, "code": "return 'T-' + id;" } } },
				  "body": {
				    "count": { "$oc_script": {
				      "inputs": { "steps": "{#getTicket_1.rs.body.$.steps}" },
				      "code": "return steps.filter(step => step.open).length;" } },
				    "ticket": [ { "$oc_script": {
				      "inputs": { "title": "{#getTicket_1.rs.body.$.title}" },
				      "code": "return { title: title.toUpperCase(), closed: false, owner: null };" } } ],
				    "room": { "$oc_script": { "code": "return null;" } }, "text": "New" } }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(statesOf(run)).as("the states of the nodes")
			.isEqualTo(Map.of("getTicket_1", "done", "notify_1", "done"));
		assertThat(requests()).containsExactly("GET " + TICKET, "POST " + MESSAGES + "?ids=1&ids=2&ids=3");
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)).withHeader("X-Ticket", equalTo("T-4711"))
			.withRequestBody(equalToJson("""
					{ "count": 2, "ticket": [ { "title": "%s", "closed": false, "owner": null } ], "room": null,
					  "text": "New" }""".formatted(title.toUpperCase()))));
		assertNoValueOfTheTicketIn(run, output);
	}

	/** Each run of the code gives another key, so the 2 requests have the same key only after 1 run. */
	@Test
	void theLaterNodeGetsTheSameResultWhenItReadsTheRequestOfTheNodeWithTheScript() {
		Map<String, Object> run = run("notify_1", postTo(MESSAGES, """
				{ "body": { "message": { "key": { "$oc_script": { "code": "return 'Key-' + Math.random();" } } } } }"""),
				"sendReport_1", postTo(REPORTS, """
						{ "body": { "key": "{#notify_1.rq.body.$.message.key}" } }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		String sent = bodyOfTheRequestTo(MESSAGES).path("message").path("key").asString();
		assertThat(sent).as("the result of the script").startsWith("Key-");
		assertThat(bodyOfTheRequestTo(REPORTS).path("key").asString()).as("the key that the later node read")
			.isEqualTo(sent);
	}

	/** The later node reads the response of the node whose URL is the script. */
	@Test
	void theExternalSystemGetsTheRequestWhenTheScriptOfAnOperationNodeGivesAUrlOfTheConnector() {
		Map<String, Object> run = run("getTicket_1", getTicket(), "closeTicket_1", closeTicketAt("""
				{ "inputs": { "base": { "$oc_expr": "{url}" }, "ticket": "{#getTicket_1.rs.body.$}" },
				  "code": "const kind = ticket.steps.length > 2 ? 'incidents' : 'requests';\\nreturn base + '/' + kind + '/' \
				+ encodeURIComponent(ticket.id);" }"""), "sendReport_1", postTo(REPORTS, """
						{ "body": { "id": "{#closeTicket_1.rs.body.$.id}" } }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(requests()).containsExactly("GET " + TICKET, "POST /incidents/4711", "POST " + REPORTS);
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/incidents/4711"))
			.withHeader("X-Api-Key", equalTo(apiKey))
			.withRequestBody(equalToJson("{ \"state\": \"closed\" }")));
		external.server().verify(1,
				postRequestedFor(urlPathEqualTo(REPORTS)).withRequestBody(equalToJson("{ \"id\": 9001 }")));
	}

	/**
	 * The host name {@code localhost} is another address of the same server, and the connector accepts only the one with
	 * {@code 127.0.0.1}. So a request to it would be in the record of the server.
	 */
	@Test
	void readGivesNewAddressAndNoRequestGoesOutWhenTheScriptOfAnOperationNodeGivesAnotherAddress(CapturedOutput output) {
		Map<String, Object> run = run("getTicket_1", getTicket(), "closeTicket_1", closeTicketAt("""
				{ "inputs": { "title": "{#getTicket_1.rs.body.$.title}" }, "code": "return 'OTHER/tickets/' + title;" }"""
			.replace("OTHER", external.localhostUrl())), "sendReport_1", postTo(REPORTS, "{ \"body\": \"Closed\" }"));

		assertFailedAtTheNode("closeTicket_1", run);
		assertThat(singleErrorOf(run)).as("the error")
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "closeTicket_1")
			.containsEntry("path", "/draft/nodes/closeTicket_1/url")
			.containsEntry("code", "new-address");
		assertNoValueOfTheTicketIn(run, output);
	}

	/** The code of the script has the error in line 3. */
	@Test
	void readGivesScriptFailedAtTheScriptAndNoRequestGoesOutWhenAScriptInABodyStopsWithAnError(CapturedOutput output) {
		Map<String, Object> run = run("getTicket_1", getTicket(), "notify_1", postTo(MESSAGES, """
				{ "body": { "text": "New", "ticket": [ { "name": { "$oc_script": {
				  "inputs": { "title": "{#getTicket_1.rs.body.$.title}" },
				  "code": "const text = title;\\n\\nnull.x;\\nreturn text;" } } } ] } }"""), "sendReport_1",
				postTo(REPORTS, "{ \"body\": \"Sent\" }"));

		assertFailedAtTheNode("notify_1", run);
		assertThat(singleErrorOf(run)).as("the error")
			.containsOnlyKeys("alias", "path", "code", "line", "error", "message")
			.containsEntry("alias", "notify_1")
			.containsEntry("path", "/draft/nodes/notify_1/request/body/ticket/0/name/$oc_script")
			.containsEntry("code", "script-failed")
			.containsEntry("line", 3)
			.containsEntry("error", "TypeError");
		assertNoValueOfTheTicketIn(run, output);
	}

	/** Asserts that the run failed at this node, and that only the request for the ticket went out. */
	private static void assertFailedAtTheNode(String alias, Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(statesOf(run)).as("the states of the nodes")
			.isEqualTo(Map.of("getTicket_1", "done", alias, "failed", "sendReport_1", "not-started"));
		assertThat(requests()).as("the requests to the external system").containsExactly("GET " + TICKET);
	}

	/** The scripts of a test get the title as an input, and most of them give it as a part of the result. */
	private void assertNoValueOfTheTicketIn(Map<String, Object> run, CapturedOutput output) {
		assertThat(run.toString()).as("the run record").doesNotContain(title, title.toUpperCase());
		assertThat(output.getAll()).as("the application log").doesNotContain(title, title.toUpperCase());
	}

	/** @return the state of each node by its alias */
	private static Map<String, Object> statesOf(Map<String, Object> run) {
		Map<String, Object> states = new LinkedHashMap<>();
		nodesOf(run).forEach((alias, node) -> states.put(alias, node.get("state")));
		return states;
	}

	/** @return the method, the path and the query of each request to the external system, in the order of arrival */
	private static List<String> requests() {
		return external.server()
			.getAllServeEvents()
			.reversed()
			.stream()
			.map(event -> event.getRequest().getMethod() + " " + event.getRequest().getUrl())
			.toList();
	}

	/** @return the JSON body of the only request to the path */
	private static JsonNode bodyOfTheRequestTo(String path) {
		List<LoggedRequest> requests = external.server().findAll(postRequestedFor(urlPathEqualTo(path)));
		assertThat(requests).as("the requests to %s", path).hasSize(1);
		return JSON.readTree(requests.getFirst().getBodyAsString());
	}

	private static String getTicket() {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + external.url() + TICKET + "\" }";
	}

	/** @param request the field {@code request} of the node as JSON */
	private static String postTo(String path, String request) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + external.url() + path
				+ "\", \"request\": " + request + " }";
	}

	/**
	 * Makes a connector of the owner, which accepts only {@link FakeExternalSystem#url()}.
	 *
	 * @param script the inputs and the code of the script for the URL, as JSON
	 * @return an {@code operation} node with this connector
	 */
	private String closeTicketAt(String script) {
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", false, ""));
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk", invoker, Map.of("url", external.url(), "apiKey", apiKey))
			.toString()));
		return "{ \"type\": \"operation\", \"connector\": \"" + connector + "\", \"method\": \"POST\", \"url\": { "
				+ "\"$oc_script\": " + script + " }, \"request\": { \"header\": { \"X-Api-Key\": \"{apiKey}\" }, "
				+ "\"body\": { \"state\": \"closed\" } } }";
	}

	/**
	 * Makes a workflow of the owner, which core must keep, starts it, and gives the run record after the end of the run.
	 *
	 * @param aliasesAndNodes the alias and the JSON text of each node, in the order of the workflow
	 */
	private Map<String, Object> run(String... aliasesAndNodes) {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < aliasesAndNodes.length; i += 2) {
			nodes.put(aliasesAndNodes[i], aliasesAndNodes[i + 1]);
		}
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).put("name", "Sync " + UUID.randomUUID()).toString()));
		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), workflow);
		RunAssertions.assertWaiting(start);
		return RunRequests.awaitTheEnd(mvc, RunRequests.runOf(start));
	}

}
