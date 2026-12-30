package io.opencelium.execution.node;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// No secret may stay in the memory during a wait. A new question for the secret after the wait shows that the node does
/// not use the plaintext of the first try again. The first request to the external system gets 503, and the others 200.
@Timeout(60)
class NodeRepeatSecretsTest {

	private static final String TOKEN = "{#global.token}";

	private static final String PROXY_USERNAME = "oc-proxy";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private static TestProxy proxy;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final FakeWait wait = new FakeWait(clock);

	private final String secret = "Secret-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystemAndTheProxy() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
		proxy = new TestProxy();
	}

	@AfterAll
	static void stopTheExternalSystemAndTheProxy() {
		proxy.close();
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswer503Only1Time() {
		proxy.reset();
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(json(200, "{ \"items\": [] }")));
		externalSystem.stubFor(any(anyUrl()).inScenario("busy")
			.whenScenarioStateIs(Scenario.STARTED)
			.willSetStateTo("free")
			.willReturn(json(503, "{ \"error\": \"busy\" }")));
	}

	@Test
	void sendAsksForTheProtectedItemAgainAndSendsTheSameHeaderWhenItRepeatsTheRequest() {
		FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password", secret);
		AtomicInteger readsBeforeTheWait = new AtomicInteger();
		wait.during(() -> readsBeforeTheWait.set(secrets.protectedReads()));

		NodeResult result = execute(anOperation("\"request\": { \"header\": { \"X-Key\": \"{password}\" } }"),
				new FakeRunValues(), secrets);

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of(secret, secret), headersOfTheRequests("X-Key"));
		assertTrue(secrets.protectedReads() > readsBeforeTheWait.get(), "a new question after the wait");
	}

	@ParameterizedTest
	@ValueSource(strings = { "\"Bearer {#global.token}\"",
			"{ \"$oc_expr\": \"concat('Bearer ', {#global.token})\" }" })
	void sendAsksForTheSecretGlobalVariableAgainAndSendsTheSameHeaderWhenItRepeatsTheRequest(String header) {
		FakeRunValues values = new FakeRunValues().withSecret(TOKEN, secret).withValue("{#global.team}", "blue");
		AtomicInteger questionsBeforeTheWait = new AtomicInteger();
		wait.during(() -> questionsBeforeTheWait.set(questionsForTheToken(values)));

		NodeResult result = execute(aRequest("\"Authorization\": " + header + ", \"X-Team\": \"{#global.team}\""), values,
				FakeNodeSecrets.none());

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of("Bearer " + secret, "Bearer " + secret), headersOfTheRequests("Authorization"));
		assertEquals(List.of("blue", "blue"), headersOfTheRequests("X-Team"));
		assertTrue(questionsForTheToken(values) > questionsBeforeTheWait.get(), "a new question after the wait");
	}

	/// The request client zeroes the proxy password after each send.
	@ParameterizedTest(name = "an operation node: {0}")
	@ValueSource(booleans = { true, false })
	void sendGivesTheProxyItsPasswordAgainWhenItRepeatsTheRequest(boolean anOperationNode) {
		proxy.requireCredentials(PROXY_USERNAME, secret);
		FakeNodeSecrets secrets = FakeNodeSecrets.withProxy(() -> Optional.of(new RequestProxy(
				new ProxyAddress("127.0.0.1", proxy.port()), PROXY_USERNAME, secret.getBytes(StandardCharsets.UTF_8),
				List.of())));

		NodeResult result = execute(anOperationNode ? anOperation("\"request\": {}") : aRequest(""), new FakeRunValues(),
				secrets);

		assertInstanceOf(NodeResult.Done.class, result);
		ProxyRequest expected = new ProxyRequest("GET", systemUrl() + "/items",
				TestProxy.basicAuthorization(PROXY_USERNAME, secret));
		assertEquals(List.of(expected, expected), proxy.requests());
	}

	/// The list ends after its first page, because this page has no element.
	@Test
	void sendAsksForTheProtectedStartValueOfAListAgainWhenItRepeatsTheFirstPage() {
		FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password", "4711");
		AtomicInteger readsBeforeTheWait = new AtomicInteger();
		wait.during(() -> readsBeforeTheWait.set(secrets.protectedReads()));

		NodeResult result = execute(
				node("getItems_1", operationOf("GET", "{url}/items", """
						"request": { "query": { "startAt": "{password}" } }"""),
						aConnector().withPagination(new Pagination("offset", "startAt", null, null, null, "body.$.items",
								null, null)).build()),
				new FakeRunValues(), secrets);

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of("/items?startAt=4711", "/items?startAt=4711"),
				requestsAtTheExternalSystem().stream().map(LoggedRequest::getUrl).toList());
		assertTrue(secrets.protectedReads() > readsBeforeTheWait.get(), "a new question after the wait");
	}

	/// In a real run, the item has the same value for each try. Another one after the wait shows that no URL with the
	/// value stayed in the memory. The third page gets 503.
	@ParameterizedTest(name = "{0} and then {1}")
	@CsvSource({ "?page=2, ?page=3, items?page=2, items?page=3", "more/2, ?page=3, more/2, more/2?page=3",
			"more/2, 3, more/2, more/3" })
	void sendMakesTheUrlOfTheThirdPageAgainFromTheProtectedItemWhenItRepeatsThatPage(String firstNext, String secondNext,
			String second, String third) {
		String afterTheWait = "Other-" + UUID.randomUUID();
		FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password", secret);
		wait.during(() -> secrets.changeTo("password", afterTheWait));
		answerInOrder(json(200, page(1, firstNext)), json(200, page(2, secondNext)), json(503, "{}"),
				json(200, "{ \"items\": [ 3 ] }"));

		NodeResult result = execute(
				node("getItems_1", operationOf("GET", "{url}/{password}/items", "\"request\": {}"),
						aConnector().withPagination(
								new Pagination("link", null, null, null, "body.$.next", "body.$.items", null, null)).build()),
				new FakeRunValues(), secrets);

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(
				List.of("/" + secret + "/items", "/" + secret + "/" + second, "/" + secret + "/" + third,
						"/" + afterTheWait + "/" + third),
				externalSystem.findAll(anyRequestedFor(anyUrl())).stream().map(LoggedRequest::getUrl).toList());
	}

	private NodeResult execute(NodeInput node, FakeRunValues values, FakeNodeSecrets secrets) {
		NodeResult result = sendWithRepeats(action, withRetry(node, 2, 5), List.of(), values, new RunKeptValues(clock),
				secrets, wait);
		assertEquals(List.of(Duration.ofSeconds(5)), wait.lengths());
		return result;
	}

	private static NodeInput anOperation(String fields) {
		return node("getItems_1", operationOf("GET", "{url}/items", fields), aConnector().build());
	}

	private static NodeInput aRequest(String headers) {
		return withSecretVariable(node("getItems_1", """
				{ "type": "request", "method": "GET", "url": "%s/items", "request": { "header": { %s } } }"""
			.formatted(systemUrl(), headers)), "token", systemUrl());
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl());
	}

	private static int questionsForTheToken(FakeRunValues values) {
		return Math.toIntExact(values.questions().stream().filter(TOKEN::equals).count());
	}

	private static List<String> headersOfTheRequests(String name) {
		return requestsAtTheExternalSystem().stream().map(request -> request.getHeader(name)).toList();
	}

	private static List<LoggedRequest> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(urlPathEqualTo("/items")));
	}

	private static String page(int item, String next) {
		return "{ \"items\": [ " + item + " ], \"next\": \"" + next + "\" }";
	}

	private static void answerInOrder(ResponseDefinitionBuilder... responses) {
		externalSystem.resetAll();
		String before = Scenario.STARTED;
		for (int i = 0; i < responses.length; i++) {
			String after = "after the response " + i;
			externalSystem.stubFor(any(anyUrl()).inScenario("pages")
				.whenScenarioStateIs(before)
				.willSetStateTo(after)
				.willReturn(responses[i]));
			before = after;
		}
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
