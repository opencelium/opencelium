package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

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

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A run obeys the limits that the owner gave the connector, and no request fails because of a limit. Each round of the
/// workflow sends 1 request with the connector.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunLimitsOfAConnectorIntegrationTest {

	private static final String STATUS = "/status";

	private static final Duration LONGEST_START = Duration.ofSeconds(10);

	/// A server without limits would show more requests much earlier.
	private static final Duration LOOK_FOR_MORE_REQUESTS = Duration.ofSeconds(1);

	/// The external system shows when a request arrives, and not when it goes out. So 11 requests can arrive in a little
	/// less than the second of the pace.
	private static final long SHORTEST_PERIOD_MILLIS = 500;

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunLimitsOfAConnectorIntegrationTest.class, () -> dataDir);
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
		external = new FakeExternalSystem(60);
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void answerEachRequest() {
		external.release();
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(STATUS)).willReturn(okJson("""
				{ "version": "4.2" }""")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/// Without the limit, each of the 2 runs opens 10 requests together.
	@Test
	void theExternalSystemHas5OpenRequestsAndEachRunCompletesWhen2RunsUseAConnectorWith5ParallelRequests() {
		ObjectNode connector = aConnector();
		connector.putObject("limits").put("maxParallelRequests", 5);
		String workflow = makeALoop(make(connector), 10, 10);
		external.holdAnswers();

		String first = start(workflow);
		String second = start(workflow);

		await().atMost(LONGEST_START).until(() -> arrivalsInMillis().size() >= 5);
		await().during(LOOK_FOR_MORE_REQUESTS)
			.atMost(LONGEST_START)
			.untilAsserted(() -> assertThat(arrivalsInMillis()).as("the open requests of the 2 runs").hasSize(5));
		external.release();
		assertCompleted(RunRequests.awaitTheEnd(mvc, first));
		assertCompleted(RunRequests.awaitTheEnd(mvc, second));
		assertThat(arrivalsInMillis()).as("the requests of the 2 runs").hasSize(20);
	}

	@Test
	void theExternalSystemGetsNoSecondWithMoreThan10RequestsWhen40RoundsUseAConnectorWithAPaceOf10In1Second() {
		ObjectNode connector = aConnector();
		connector.putObject("limits").putObject("pace").put("requests", 10).put("seconds", 1);

		Map<String, Object> run = RunRequests.awaitTheEnd(mvc, start(makeALoop(make(connector), 40, 20)));

		assertCompleted(run);
		List<Long> arrivals = arrivalsInMillis();
		assertThat(arrivals).as("the requests of the 40 rounds").hasSize(40);
		assertThat(IntStream.range(0, 30).mapToObj(first -> arrivals.get(first + 10) - arrivals.get(first)))
			.as("the milliseconds from each request to the tenth one after it")
			.allMatch(millis -> millis >= SHORTEST_PERIOD_MILLIS);
	}

	private static void assertCompleted(Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
	}

	private static List<Long> arrivalsInMillis() {
		return external.server()
			.getAllServeEvents()
			.stream()
			.map(event -> event.getRequest().getLoggedDate().getTime())
			.sorted()
			.toList();
	}

	private ObjectNode aConnector() {
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}" + STATUS, true, ""));
		return ConnectorRequests.body("Desk", invoker,
				Map.of("url", external.url(), "apiKey", "Key-" + UUID.randomUUID()));
	}

	private String make(ObjectNode connector) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), connector.toString()));
	}

	private String makeALoop(String connector, int rounds, int concurrency) {
		String items = IntStream.rangeClosed(1, rounds).mapToObj(Integer::toString).collect(Collectors.joining(", "));
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), """
				{ "name": "Sync %s",
				  "draft": {
				    "nodes": {
				      "loop_1": { "type": "loop", "items": "[%s]", "concurrency": %d },
				      "getStatus_1": { "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET",
				        "url": "{url}/status", "request": { "header": { "X-Api-Key": "{apiKey}" } } } },
				    "order": [ { "alias": "loop_1", "body": [ { "alias": "getStatus_1" } ] } ] } }
				""".formatted(UUID.randomUUID(), items, concurrency, connector)));
	}

	private String start(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
	}

}
