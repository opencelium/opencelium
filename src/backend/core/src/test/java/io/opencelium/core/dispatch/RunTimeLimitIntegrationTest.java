package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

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
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
class RunTimeLimitIntegrationTest {

	private static final String STATUS = "/status";

	private static final String MESSAGES = "/messages";

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunTimeLimitIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	MongoTemplate mongo;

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
	void answerTheMessagesAtOnce() {
		external.server().resetAll();
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void readGivesTimeoutAndTheConnectorDoesNotChangeWhenTheNodeHas2SecondsAndTheResponseNeeds5() {
		answerTheStatusAfter(5_000);
		String connector = makeAConnectorWith(10);
		MvcTestResult before = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);

		Map<String, Object> run = run(Map.of("getStatus_1", getStatus(connector, "\"timeoutSeconds\": 2, ")));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "getStatus_1")
			.containsEntry("path", "/draft/nodes/getStatus_1")
			.containsEntry("code", "timeout");
		assertThat(singleErrorOf(run).get("message")).asString().contains("in 2 seconds", "timeoutSeconds");
		assertThat(nodesOf(run).get("getStatus_1")).as("the node").containsEntry("state", "failed");
		MvcTestResult after = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);
		assertThat(before).bodyJson().extractingPath("$.timeoutSeconds").isEqualTo(10);
		assertThat(LoginRequests.bodyOf(after)).as("the connector after the run").isEqualTo(LoginRequests.bodyOf(before));
		assertThat(after.getResponse().getHeader(HttpHeaders.ETAG)).as("the revision number of the connector")
			.isEqualTo(before.getResponse().getHeader(HttpHeaders.ETAG));
	}

	@Test
	void readGivesTimeoutWhenARequestNodeHas2SecondsAndTheResponseNeeds5() {
		external.server().stubFor(
				post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204).withFixedDelay(5_000)));

		Map<String, Object> run = run(Map.of("notify_1", sendMessage("\"timeoutSeconds\": 2, ")));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "notify_1").containsEntry("code", "timeout");
		assertThat(singleErrorOf(run).get("message")).asString().contains("in 2 seconds", "timeoutSeconds");
	}

	@Test
	void readGivesTimeoutOnlyForTheNodeWithoutTheFieldWhenTheConnectorHas1SecondAndTheResponseNeeds3() {
		answerTheStatusAfter(3_000);
		String connector = makeAConnectorWith(1);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getStatus_1", getStatus(connector, "\"timeoutSeconds\": 10, "));
		nodes.put("getStatus_2", getStatus(connector, ""));

		Map<String, Object> run = run(nodes);

		assertThat(nodesOf(run).get("getStatus_1")).as("the node with 10 seconds")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertThat(nodesOf(run).get("getStatus_2")).as("the node without the field").containsEntry("state", "failed");
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "getStatus_2").containsEntry("code", "timeout");
	}

	/// The engine has the limits 1 and 300 a second time. The first node continues after an error, because a slow computer
	/// can need more than 1 second for its request.
	@Test
	void readGivesTheCompletedRunWhenTheNodesHaveTheLowestAndTheHighestTimeLimitThatASaveAccepts() {
		answerTheStatusAfter(0);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getStatus_1",
				getStatus(makeAConnectorWith(10), "\"timeoutSeconds\": 1, \"onError\": \"continue\", "));
		nodes.put("notify_1", sendMessage("\"timeoutSeconds\": 300, "));

		Map<String, Object> run = run(nodes);

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(nodesOf(run).get("notify_1")).as("the node with 300 seconds").containsEntry("state", "done");
	}

	/// A save refuses each of these values, so the test changes the stored workflow.
	@ParameterizedTest(name = "{1} at {0}")
	@MethodSource("valuesThatNoSaveAccepts")
	void readGivesInternalErrorAndNoRequestGoesOutWhenTheStoredTimeLimitIsOneThatNoSaveAccepts(String alias,
			Object value) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("notify_1", sendMessage(""));
		nodes.put("notify_2", sendMessage(""));
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": \"1 == 1\" }");
		String workflow = make(nodes);
		StoredWorkflows.setField(mongo, workflow, "nodes." + alias + ".timeoutSeconds", value);

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes", Map.of("notify_1", NOT_STARTED, "notify_2", NOT_STARTED, "if_1", NOT_STARTED));
		assertThat(singleErrorOf(run)).containsEntry("code", "internal-error");
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	static Stream<Arguments> valuesThatNoSaveAccepts() {
		return Stream.of(arguments("notify_2", 301), arguments("notify_2", 0), arguments("notify_2", "30"),
				arguments("notify_2", null), arguments("if_1", 30));
	}

	private static void answerTheStatusAfter(int milliseconds) {
		external.server().stubFor(get(urlPathEqualTo(STATUS))
			.willReturn(okJson("{ \"version\": \"4.2\" }").withFixedDelay(milliseconds)));
	}

	private String makeAConnectorWith(int timeoutSeconds) {
		ObjectNode body = ConnectorRequests.body("Desk",
				InvokerChanges.upload(mvc, owner, "status-desk.xml", InvokerFiles.statusDesk("{url}/status", true, "")),
				Map.of("url", external.url(), "apiKey", "Key-" + UUID.randomUUID()));
		body.put("timeoutSeconds", timeoutSeconds);
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	private static String getStatus(String connector, String moreFields) {
		return """
				{ "type": "operation", %s "connector": "%s", "operation": "getStatus", "method": "GET",
				  "url": "{url}/status", "request": { "header": { "X-Api-Key": "{apiKey}" } } }
				""".formatted(moreFields, connector);
	}

	private static String sendMessage(String moreFields) {
		return "{ \"type\": \"request\", %s \"method\": \"POST\", \"url\": \"%s/messages\" }".formatted(moreFields,
				external.url());
	}

	private String make(Map<String, String> nodes) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	private Map<String, Object> run(Map<String, String> nodes) {
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), make(nodes));
	}

}
