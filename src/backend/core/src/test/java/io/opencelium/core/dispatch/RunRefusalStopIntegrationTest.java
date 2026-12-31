package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// Each wait after a refusal takes 60 seconds or more. Each test accepts only an end of the run that comes much earlier.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunRefusalStopIntegrationTest {

	private static final String LOGIN = "/oauth/token";

	private static final String TICKETS = "/tickets/1";

	private static final Duration LONGEST_START = Duration.ofSeconds(10);

	/// The run record shows a change 2 seconds later at the latest, so it shows each start and end of a node before it.
	private static final Duration WAIT_OF_THE_NODE = Duration.ofSeconds(3);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunRefusalStopIntegrationTest.class, () -> dataDir);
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
		external.release();
		external.server().resetAll();
		external.server()
			.stubFor(any(anyUrl())
				.willReturn(okJson("{ \"access_token\": \"%s\" }".formatted("Token-" + UUID.randomUUID()))));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/// The connector has no limits, so the wait takes 60 seconds without the header.
	@ParameterizedTest(name = "Retry-After: {0}")
	@CsvSource(value = { "3600", "NONE" }, nullValues = "NONE")
	void stopEndsTheRunAndTheNodeIsNotStartedWhenItWaitsAfterTheRefusalOfAnotherNode(@Nullable String retryAfter) {
		answer(TICKETS, aRefusal(retryAfter));
		String connector = makeATokenDesk();
		String run = start("{ \"getTickets_1\": %s, \"getTickets_2\": %s }".formatted(
				getTicketsOf(connector, "\"onError\": \"continue\""), getTicketsOf(connector, "\"onError\": \"stop\"")),
				"[ { \"alias\": \"getTickets_1\" }, { \"alias\": \"getTickets_2\" } ]");
		awaitTheWaitAfter(run, "GET " + TICKETS);
		assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run))).as("the nodes in the wait")
			.containsEntry("getTickets_2", Map.of("state", "not-started"));

		Map<String, Object> stopped = stop(run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped");
		assertThat(nodesOf(stopped).get("getTickets_1")).as("the refused node").containsEntry("state", "failed")
			.containsEntry("statusCode", 429);
		assertThat(nodesOf(stopped)).as("the nodes").containsEntry("getTickets_2", Map.of("state", "not-started"));
		assertThat(requests()).as("the requests after the end").containsExactly("GET " + TICKETS);
	}

	/// The login of the first node is open when the external system refuses the second node.
	@Test
	void stopEndsTheRunAndTheNodeIsStoppedWhenTheRefusalComesBetweenItsLoginAndItsRequest() {
		answer(TICKETS, aRefusal("3600"));
		external.holdAnswersTo(LOGIN);
		external.holdAnswersTo(TICKETS);
		String connector = makeATokenDesk();
		String run = start("{ \"parallel_1\": { \"type\": \"parallel\" }, \"getStatus_1\": %s, \"getTickets_1\": %s }"
			.formatted(getStatusOf(connector, "\"onError\": \"stop\""),
					getTicketsOf(connector, "\"onError\": \"continue\"")),
				"""
				[ { "alias": "parallel_1", "branches": [
				    [ { "alias": "getStatus_1" } ], [ { "alias": "getTickets_1" } ] ] } ]
				""");
		await().atMost(LONGEST_START)
			.untilAsserted(() -> assertThat(requests()).as("the open requests")
				.containsExactly("GET " + TICKETS, "POST " + LOGIN));
		external.releaseAnswersTo(TICKETS);
		await().atMost(LONGEST_START)
			.untilAsserted(() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("getTickets_1"))
				.as("the refused node").containsEntry("state", "failed"));
		external.releaseAnswersTo(LOGIN);
		awaitTheWaitAfter(run, "GET " + TICKETS, "POST " + LOGIN);
		assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("getStatus_1")).as("the node in its wait")
			.containsEntry("state", "running");

		Map<String, Object> stopped = stop(run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped");
		assertThat(nodesOf(stopped).get("getStatus_1")).as("the node").containsEntry("state", "stopped");
		assertThat(requests()).as("the requests after the end").containsExactly("GET " + TICKETS, "POST " + LOGIN);
	}

	/// The own wait of the node ends after 1 second.
	@Test
	void stopEndsTheRunWithTheErrorOfTheRefusedTryWhenTheNodeWaitsBeforeItsNextTry() {
		answer(TICKETS, aRefusal(null));
		String run = start("{ \"getTickets_1\": %s }".formatted(
				getTicketsOf(makeATokenDesk(), "\"retry\": { \"maxAttempts\": 3, \"delaySeconds\": 1 }")),
				"[ { \"alias\": \"getTickets_1\" } ]");
		awaitTheWaitAfter(run, "GET " + TICKETS);

		Map<String, Object> stopped = stop(run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped");
		assertThat(nodesOf(stopped).get("getTickets_1")).as("the node").containsEntry("state", "failed")
			.containsEntry("statusCode", 429)
			.doesNotContainKey("repeats");
		assertThat(singleErrorOf(stopped)).as("the error of the refused try").containsEntry("alias", "getTickets_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 429);
		assertThat(requests()).as("the requests after the end").containsExactly("GET " + TICKETS);
	}

	/// Each of the 4 rounds needs the login, and only 1 round at a time can send it. The others wait for it at the refusal.
	@Test
	void stopEndsTheRunWhenAllRoundsWaitForTheLoginThatTheExternalSystemRefused() {
		answer(LOGIN, aRefusal("3600"));
		external.holdAnswersTo(LOGIN);
		String run = start("""
				{ "loop_1": { "type": "loop", "items": "[1, 2, 3, 4]", "concurrency": 4 }, "getStatus_1": %s }
				""".formatted(getStatusOf(makeATokenDesk(), "\"onError\": \"continue\"")), """
				[ { "alias": "loop_1", "body": [ { "alias": "getStatus_1" } ] } ]""");
		await().during(Duration.ofSeconds(1))
			.atMost(LONGEST_START)
			.untilAsserted(() -> assertThat(requests()).as("the open login").containsExactly("POST " + LOGIN));
		external.releaseAnswersTo(LOGIN);
		awaitTheWaitAfter(run, "POST " + LOGIN);

		Map<String, Object> stopped = stop(run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped");
		assertThat(requests()).as("the requests after the end").containsExactly("POST " + LOGIN);
	}

	private static void answer(String path, ResponseDefinitionBuilder response) {
		external.server().stubFor(any(urlPathEqualTo(path)).willReturn(response));
	}

	private static ResponseDefinitionBuilder aRefusal(@Nullable String retryAfter) {
		ResponseDefinitionBuilder refusal = aResponse().withStatus(429);
		return retryAfter == null ? refusal : refusal.withHeader("Retry-After", retryAfter);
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

	private String makeATokenDesk() {
		String invoker = InvokerChanges.upload(mvc, owner, "token-desk.xml",
				InvokerFiles.tokenDeskWithLifetime("{url}" + LOGIN, "3600"));
		ObjectNode connector = ConnectorRequests.body("Desk", invoker,
				Map.of("url", external.url(), "clientSecret", "Secret-" + UUID.randomUUID()));
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), connector.toString()));
	}

	private String start(String nodesAsJson, String orderAsJson) {
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), """
				{ "name": "Sync %s", "draft": { "nodes": %s, "order": %s } }
				""".formatted(UUID.randomUUID(), nodesAsJson, orderAsJson)));
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
	}

	/// Needs the login.
	private static String getStatusOf(String connector, String moreFields) {
		return """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/status", %s,
				  "request": { "header": { "Authorization": "Bearer {accessToken}" } } }"""
			.formatted(connector, moreFields);
	}

	/// Needs no login.
	private static String getTicketsOf(String connector, String moreFields) {
		return """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets/1", %s,
				  "request": {} }""".formatted(connector, moreFields);
	}

}
