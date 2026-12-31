package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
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

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunRefusalRuleIntegrationTest {

	private static final String LOGIN = "/oauth/token";

	private static final String STATUS = "/status";

	/// Longer than the wait of the node before its next try, so only the wait after the refusal can be this long.
	private static final int PERIOD_SECONDS = 3;

	/// The timer of a wait can be some milliseconds ahead of the clock that gives the time of a request.
	private static final long TOLERANCE_MILLIS = 100;

	private static final String TWO_TRIES = "\"retry\": { \"maxAttempts\": 2, \"delaySeconds\": 1 }";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunRefusalRuleIntegrationTest.class, () -> dataDir);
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
	void answerEachRequest() {
		external.server().resetAll();
		external.server()
			.stubFor(any(anyUrl())
				.willReturn(okJson("{ \"access_token\": \"%s\" }".formatted("Token-" + UUID.randomUUID()))));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@ParameterizedTest
	@ValueSource(strings = { LOGIN, STATUS })
	void theNodeSendsTheRefusedRequestAgainAfter1PeriodWhenA200HasTheTextOfARefusalRule(String refusedPath) {
		refuseTheFirstRequestTo(refusedPath, "THROTTLED");

		Map<String, Object> ended = runWithARuleFor("THROTTLED", TWO_TRIES);

		assertThat(ended).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(ended).get("getStatus_1")).as("the node").containsEntry("state", "done")
			.containsEntry("repeats", 1);
		List<Long> arrivals = arrivalsOf(refusedPath);
		assertThat(arrivals).as("the requests to %s", refusedPath).hasSize(2);
		assertThat(arrivals.getLast() - arrivals.getFirst()).as("the milliseconds of the wait")
			.isGreaterThanOrEqualTo(PERIOD_SECONDS * 1_000L - TOLERANCE_MILLIS);
	}

	@Test
	void theNodeShowsDoneAfter1RequestWhenA200DoesNotHaveTheTextOfTheRefusalRule() {
		Map<String, Object> ended = runWithARuleFor("THROTTLED", TWO_TRIES);

		assertThat(ended).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(ended).get("getStatus_1")).as("the node").containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertThat(arrivalsOf(STATUS)).as("the requests of the node").hasSize(1);
	}

	@ParameterizedTest
	@ValueSource(strings = { LOGIN, STATUS })
	void theNodeFailsAndTheRunRecordAndTheLogHoldNoTextOfTheRuleWhenTheNodeHasNoRetry(String refusedPath,
			CapturedOutput output) {
		String text = "Text-" + UUID.randomUUID();
		refuseTheFirstRequestTo(refusedPath, text);

		Map<String, Object> ended = runWithARuleFor(text, "\"onError\": \"stop\"");

		assertThat(ended).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(ended)).as("the error").containsEntry("alias", "getStatus_1")
			.containsEntry("code", "error-condition")
			.containsEntry("statusCode", 200);
		assertThat(singleErrorOf(ended).get("message")).asString().as("the cause").contains("too many requests");
		assertThat(arrivalsOf(refusedPath)).as("the requests to %s", refusedPath).hasSize(1);
		assertThat(ended.toString()).as("the run record").doesNotContain(text);
		assertThat(output.getAll()).as("the application log").doesNotContain(text);
	}

	private static void refuseTheFirstRequestTo(String path, String text) {
		external.server()
			.stubFor(any(urlPathEqualTo(path)).inScenario(path)
				.whenScenarioStateIs(Scenario.STARTED)
				.willSetStateTo("free")
				.willReturn(okJson("{ \"state\": \"%s\" }".formatted(text))));
	}

	private static List<Long> arrivalsOf(String path) {
		return external.server()
			.getAllServeEvents()
			.stream()
			.filter(event -> event.getRequest().getUrl().equals(path))
			.map(event -> event.getRequest().getLoggedDate().getTime())
			.sorted()
			.toList();
	}

	private Map<String, Object> runWithARuleFor(String text, String moreFields) {
		String file = InvokerFiles.withRefusalRules(InvokerFiles.tokenDeskWithLifetime("{url}" + LOGIN, "3600"),
				"<response status=\"200\" contains=\"" + text + "\"/>");
		ObjectNode connector = ConnectorRequests.body("Desk", InvokerChanges.upload(mvc, owner, "token-desk.xml", file),
				Map.of("url", external.url(), "clientSecret", "Secret-" + UUID.randomUUID()));
		connector.putObject("limits").putObject("pace").put("requests", 10).put("seconds", PERIOD_SECONDS);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), connector.toString()));
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), """
				{ "name": "Sync %s", "draft": { "order": [ { "alias": "getStatus_1" } ], "nodes": { "getStatus_1": {
				    "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/status", %s,
				    "request": { "header": { "Authorization": "Bearer {accessToken}" } } } } } }
				""".formatted(UUID.randomUUID(), key, moreFields)));
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);
	}

}
