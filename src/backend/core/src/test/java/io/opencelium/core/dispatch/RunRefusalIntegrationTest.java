package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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

/// After a refusal, the connector sends nothing until the end of the wait. The waits are real here, so no wait is longer
/// than some seconds.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunRefusalIntegrationTest {

	private static final String LOGIN = "/oauth/token";

	private static final String STATUS = "/status";

	private static final Duration LONGEST_START = Duration.ofSeconds(10);

	/// Long enough for the engine to read a refusal, and to bring each other round to its request or its wait.
	private static final Duration LOOK_FOR_MORE_REQUESTS = Duration.ofSeconds(1);

	/// The timer of a wait can be some milliseconds ahead of the clock that gives the time of a request.
	private static final long TOLERANCE_MILLIS = 100;

	private static final String TWO_TRIES = "\"retry\": { \"maxAttempts\": 2, \"delaySeconds\": 1 }";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunRefusalIntegrationTest.class, () -> dataDir);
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

	@ParameterizedTest
	@ValueSource(ints = { 429, 403 })
	void theConnectorSendsNothingFor3SecondsWhenARequestIsRefusedWithARetryAfterOf3Seconds(int statusCode) {
		assertTheConnectorSendsNothingFor(Duration.ofSeconds(3), make(aStatusDesk("Desk")),
				aResponse().withStatus(statusCode).withHeader("Retry-After", "3"));
	}

	@Test
	void theConnectorSendsNothingFor1PeriodWhenARequestIsRefusedWithoutATimeAndTheConnectorHasAPace() {
		ObjectNode connector = aStatusDesk("Desk");
		connector.putObject("limits").putObject("pace").put("requests", 100).put("seconds", 4);

		assertTheConnectorSendsNothingFor(Duration.ofSeconds(4), make(connector), aResponse().withStatus(429));
	}

	/// Round 2 has an open request at the refusal of round 1. After its usual end, the LOOP has a free place for round 3.
	private void assertTheConnectorSendsNothingFor(Duration wait, String connector, ResponseDefinitionBuilder refusal) {
		answerTheFirstRequestTo("/tickets/1", refusal);
		external.holdAnswersTo("/tickets/1");
		external.holdAnswersTo("/tickets/2");
		String run = start("""
				{ "loop_1": { "type": "loop", "items": "[1, 2, 3, 4, 5, 6, 7, 8, 9, 10]", "concurrency": 2 },
				  "getTicket_1": { "type": "operation", "connector": "%s", "method": "GET",
				    "url": "{url}/tickets/:ticketId", %s,
				    "request": { "path": { "ticketId": "{#loop_1.item}" }, "header": { "X-Api-Key": "{apiKey}" } } } }
				""".formatted(connector, TWO_TRIES), """
				[ { "alias": "loop_1", "body": [ { "alias": "getTicket_1" } ] } ]""");
		await().atMost(LONGEST_START)
			.untilAsserted(() -> assertThat(arrivals()).as("the open requests of the first 2 rounds").hasSize(2));

		long beforeTheRefusal = System.currentTimeMillis();
		external.releaseAnswersTo("/tickets/1");
		awaitNoOtherRequestThan(2);
		external.releaseAnswersTo("/tickets/2");
		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc, run);

		assertThat(ended).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(ended).get("getTicket_1")).as("the node").containsEntry("state", "done")
			.containsEntry("repeats", 1);
		assertThat(arrivals()).as("the requests of the 10 rounds and the repeat").hasSize(11);
		assertThat(arrivals().get(2) - beforeTheRefusal).as("the milliseconds from the refusal to the next request")
			.isGreaterThanOrEqualTo(wait.toMillis() - TOLERANCE_MILLIS);
	}

	private static void awaitNoOtherRequestThan(int requests) {
		await().during(LOOK_FOR_MORE_REQUESTS)
			.atMost(LONGEST_START)
			.untilAsserted(() -> assertThat(arrivals()).as("the requests until now").hasSize(requests));
	}

	/// The run record shows the end of a node 2 seconds later at the latest, so the wait must be longer.
	@Test
	void onlyTheRefusedConnectorWaitsWhenANodeWithoutRetryIsRefused() {
		String desk = make(aStatusDesk("Desk"));
		String archive = make(aStatusDesk("Archive"));
		answerTheFirstRequestTo("/tickets/1", aResponse().withStatus(429).withHeader("Retry-After", "6"));
		external.holdAnswersTo("/files/1");
		String run = start("""
				{ "parallel_1": { "type": "parallel" }, "getTickets_1": %s, "getTickets_2": %s, "getFiles_1": %s,
				  "getFiles_2": %s, "getNews_1": { "type": "request", "method": "GET", "url": "%s/news" } }
				""".formatted(getOf("{url}/tickets/1", desk, "\"onError\": \"continue\""),
				getOf("{url}/tickets/2", desk, TWO_TRIES), getOf("{url}/files/1", archive, TWO_TRIES),
				getOf("{url}/files/2", archive, TWO_TRIES), external.url()), """
				[ { "alias": "parallel_1", "branches": [
				    [ { "alias": "getTickets_1" }, { "alias": "getTickets_2" } ],
				    [ { "alias": "getFiles_1" }, { "alias": "getFiles_2" }, { "alias": "getNews_1" } ] ] } ]
				""");
		await().atMost(LONGEST_START)
			.untilAsserted(() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("getTickets_1"))
				.as("the refused node").containsEntry("state", "failed").containsEntry("statusCode", 429));

		external.releaseAnswersTo("/files/1");
		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc, run);

		assertThat(ended).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(ended)).as("the error of the refused node").containsEntry("alias", "getTickets_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 429);
		assertThat(singleErrorOf(ended).get("message")).asString().as("the cause").contains("too many requests");
		long nextOfTheDesk = arrivalsOf("/tickets/2").getFirst();
		assertThat(nextOfTheDesk - arrivalsOf("/tickets/1").getFirst()).as("the milliseconds of the wait")
			.isGreaterThanOrEqualTo(6_000 - TOLERANCE_MILLIS);
		assertThat(arrivalsOf("/files/2")).as("the next request of the other connector").singleElement()
			.satisfies(arrival -> assertThat(arrival).isLessThan(nextOfTheDesk));
		assertThat(arrivalsOf("/news")).as("the request without a connector").singleElement()
			.satisfies(arrival -> assertThat(arrival).isLessThan(nextOfTheDesk));
	}

	/// At the refusal, the second round already waits for the token of the first one. It does not send the login in the wait.
	@Test
	void theNextLoginGoesOutAfterTheWaitWhenTheExternalSystemRefusesTheLogin() {
		answerTheFirstRequestTo(LOGIN, aResponse().withStatus(403).withHeader("Retry-After", "3"));
		external.holdAnswersTo(LOGIN);
		String run = start("""
				{ "loop_1": { "type": "loop", "items": "[1, 2, 3, 4]", "concurrency": 2 }, "getStatus_1": %s }
				""".formatted(getStatusOf(make(aTokenDesk()), TWO_TRIES)), """
				[ { "alias": "loop_1", "body": [ { "alias": "getStatus_1" } ] } ]""");
		awaitNoOtherRequestThan(1);

		long beforeTheRefusal = System.currentTimeMillis();
		external.releaseAnswersTo(LOGIN);
		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc, run);

		assertThat(ended).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(arrivalsOf(LOGIN)).as("the logins").hasSize(2);
		assertThat(arrivalsOf(LOGIN).getLast() - beforeTheRefusal).as("the milliseconds from the refusal to the next login")
			.isGreaterThanOrEqualTo(3_000 - TOLERANCE_MILLIS);
		assertThat(arrivalsOf(STATUS)).as("the requests of the 4 rounds").hasSize(4);
	}

	/// The text of a `Duration` shows the seconds as 481997 hours.
	@ParameterizedTest
	@ValueSource(strings = { LOGIN, STATUS })
	void theRunRecordAndTheLogHoldNoTimeOfRetryAfterWhenTheExternalSystemRefusesARequest(String refusedPath,
			CapturedOutput output) {
		String seconds = "1735192648";
		answerTheFirstRequestTo(refusedPath, aResponse().withStatus(429).withHeader("Retry-After", seconds));

		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc,
				start("{ \"getStatus_1\": %s }".formatted(getStatusOf(make(aTokenDesk()), "\"onError\": \"stop\"")),
						"[ { \"alias\": \"getStatus_1\" } ]"));

		assertThat(ended).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(ended)).as("the error").containsEntry("code", "status-code")
			.containsEntry("statusCode", 429);
		assertThat(singleErrorOf(ended).get("message")).asString().as("the cause").contains("too many requests");
		assertThat(ended.toString()).as("the run record").doesNotContain(seconds, "481997H");
		assertThat(output.getAll()).as("the application log").doesNotContain(seconds, "481997H");
	}

	private static void answerTheFirstRequestTo(String path, ResponseDefinitionBuilder response) {
		external.server().stubFor(any(urlPathEqualTo(path)).inScenario(path)
			.whenScenarioStateIs(Scenario.STARTED)
			.willSetStateTo("free")
			.willReturn(response));
	}

	/// In milliseconds, the earliest one first.
	private static List<Long> arrivals() {
		return external.server().getAllServeEvents().stream().map(RunRefusalIntegrationTest::arrivalOf).sorted().toList();
	}

	private static List<Long> arrivalsOf(String path) {
		return external.server()
			.getAllServeEvents()
			.stream()
			.filter(event -> event.getRequest().getUrl().equals(path))
			.map(RunRefusalIntegrationTest::arrivalOf)
			.sorted()
			.toList();
	}

	private static long arrivalOf(ServeEvent event) {
		return event.getRequest().getLoggedDate().getTime();
	}

	private ObjectNode aStatusDesk(String name) {
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}" + STATUS, true, ""));
		return ConnectorRequests.body(name, invoker,
				Map.of("url", external.url(), "apiKey", "Key-" + UUID.randomUUID()));
	}

	private ObjectNode aTokenDesk() {
		String invoker = InvokerChanges.upload(mvc, owner, "token-desk.xml",
				InvokerFiles.tokenDeskWithLifetime("{url}" + LOGIN, "3600"));
		return ConnectorRequests.body("Desk", invoker,
				Map.of("url", external.url(), "clientSecret", "Secret-" + UUID.randomUUID()));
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

	private static String getOf(String url, String connector, String moreFields) {
		return """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "%s", %s,
				  "request": { "header": { "X-Api-Key": "{apiKey}" } } }""".formatted(connector, url, moreFields);
	}

	private static String getStatusOf(String connector, String moreFields) {
		return """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/status", %s,
				  "request": { "header": { "Authorization": "Bearer {accessToken}" } } }"""
			.formatted(connector, moreFields);
	}

}
