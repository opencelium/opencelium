package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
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
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// The connector `Desk` permits 1 request in 1 hour, so a wait for the second one never ends itself. Each test accepts only
/// an end of the run that comes much earlier.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunTurnOfAConnectorStopIntegrationTest {

	private static final String LOGIN = "/oauth/token";

	private static final Duration LONGEST_START = Duration.ofSeconds(10);

	/// The run record shows a change 2 seconds later at the latest, so it shows each start and end of a node before it.
	private static final Duration WAIT_OF_THE_NODE = Duration.ofSeconds(3);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunTurnOfAConnectorStopIntegrationTest.class, () -> dataDir);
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

	/// The answer to the login has a token, and the other nodes do not read it.
	@BeforeEach
	void answerEachRequest() {
		external.server().resetAll();
		external.server()
			.stubFor(any(anyUrl())
				.willReturn(okJson("{ \"access_token\": \"%s\" }".formatted("Token-" + UUID.randomUUID()))));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/// The connector `Archive` has no limits, and its node executes during the wait.
	@Test
	void stopEndsTheRunAndTheNodeIsNotStartedWhenItWaitsBeforeItsFirstRequest() {
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, ""));
		Map<String, String> values = Map.of("url", external.url(), "apiKey", "Key-" + UUID.randomUUID());
		String desk = make(withTheLimits(ConnectorRequests.body("Desk", invoker, values)));
		String archive = make(ConnectorRequests.body("Archive", invoker, values));
		String run = start("""
				{ "parallel_1": { "type": "parallel" }, "getTickets_1": %s, "getTickets_2": %s, "getFiles_1": %s }
				""".formatted(getOf("{url}/tickets/1", desk), getOf("{url}/tickets/2", desk),
				getOf("{url}/files", archive)), """
				[ { "alias": "parallel_1", "branches": [
				    [ { "alias": "getTickets_1" }, { "alias": "getTickets_2" } ], [ { "alias": "getFiles_1" } ] ] } ]
				""");
		awaitTheWaitAfter(run, "GET /files", "GET /tickets/1");
		assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("getFiles_1"))
			.as("the node of the other connector during the wait").containsEntry("state", "done");

		Map<String, Object> stopped = stop(run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped").containsEntry("errors", List.of());
		assertThat(nodesOf(stopped).get("getTickets_1")).as("the node before the wait").containsEntry("state", "done");
		assertThat(nodesOf(stopped)).as("the nodes").containsEntry("getTickets_2", Map.of("state", "not-started"));
		assertThat(requests()).as("the requests after the end").containsExactly("GET /files", "GET /tickets/1");
	}

	/// The login uses the only request of the hour.
	@Test
	void stopEndsTheRunAndTheNodeIsStoppedWhenItWaitsBetweenItsLoginAndItsRequest() {
		String invoker = InvokerChanges.upload(mvc, owner, "token-desk.xml", InvokerFiles.tokenDesk("{url}" + LOGIN));
		String desk = make(withTheLimits(ConnectorRequests.body("Desk", invoker,
				Map.of("url", external.url(), "clientSecret", "Secret-" + UUID.randomUUID()))));
		String run = start("""
				{ "getStatus_1": { "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET",
				    "url": "{url}/status", "request": { "header": { "Authorization": "Bearer {accessToken}" } } } }
				""".formatted(desk), "[ { \"alias\": \"getStatus_1\" } ]");
		awaitTheWaitAfter(run, "POST " + LOGIN);
		assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("getStatus_1")).as("the node in its wait")
			.containsEntry("state", "running");

		Map<String, Object> stopped = stop(run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped").containsEntry("errors", List.of());
		assertThat(nodesOf(stopped).get("getStatus_1")).as("the node").containsEntry("state", "stopped");
		assertThat(requests()).as("the requests after the end").containsExactly("POST " + LOGIN);
	}

	private void awaitTheWaitAfter(String run, String... requestsInAlphabeticalOrder) {
		await().during(WAIT_OF_THE_NODE)
			.atMost(LONGEST_START)
			.untilAsserted(() -> {
				assertThat(requests()).as("the requests before the stop").containsExactly(requestsInAlphabeticalOrder);
				assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run in the wait")
					.containsEntry("state", "running");
			});
	}

	private Map<String, Object> stop(String run) {
		assertThat(RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run)).as("the stop")
			.hasStatus(HttpStatus.ACCEPTED);
		return RunRequests.awaitTheEnd(mvc, run);
	}

	/// In alphabetical order, because 2 branches send their requests at the same time.
	private static List<String> requests() {
		return external.server()
			.getAllServeEvents()
			.stream()
			.map(ServeEvent::getRequest)
			.map(request -> request.getMethod() + " " + request.getUrl())
			.sorted()
			.toList();
	}

	private static ObjectNode withTheLimits(ObjectNode connector) {
		connector.putObject("limits").putObject("pace").put("requests", 1).put("seconds", 3_600);
		return connector;
	}

	private String make(ObjectNode connector) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), connector.toString()));
	}

	private String start(String nodesAsJson, String orderAsJson) {
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), """
				{ "name": "Sync %s", "draft": { "nodes": %s, "order": %s } }
				""".formatted(UUID.randomUUID(), nodesAsJson, orderAsJson)));
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
	}

	private static String getOf(String url, String connector) {
		return """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "%s",
				  "request": { "header": { "X-Api-Key": "{apiKey}" } } }""".formatted(connector, url);
	}

}
