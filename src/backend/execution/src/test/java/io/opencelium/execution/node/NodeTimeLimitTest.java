package io.opencelium.execution.node;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.aRun;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.send;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withTimeLimit;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The external system answers after a real delay, because the HTTP client has no clock that a test can move. A request
/// that must end in time gets several seconds more than its answer needs, so a slow computer does not fail the test.
@Timeout(60)
class NodeTimeLimitTest {

	private static final String ALIAS = "getItems_1";

	private static final String ITEMS = "/items";

	private static final String BODY = "{ \"id\": 4711 }";

	private static final Pagination BY_OFFSET = new Pagination("offset", "startAt", null, null, null, "body.$.items",
			"body.$.total", null);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password",
			"Password-" + UUID.randomUUID());

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequests() {
		externalSystem.resetAll();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("responsesThatNeed5Seconds")
	void sendGivesTimeoutWithTheFieldOfTheNodeWhenAnOperationNodeHas2SecondsAndTheResponseNeeds5(String form,
			ResponseDefinitionBuilder response) {
		externalSystem.stubFor(get(ITEMS).willReturn(response));

		NodeResult result = execute(withTimeLimit(getItems("\"request\": {}", aConnectorWith(10)), 2));

		assertEndedByTheNode("in 2 seconds", result);
	}

	static Stream<Arguments> responsesThatNeed5Seconds() {
		return Stream.of(arguments("the status code comes after 5 seconds", json(BODY).withFixedDelay(5_000)),
				arguments("the status code comes at once, and the body needs 5 seconds",
						json(BODY).withChunkedDribbleDelay(10, 5_000)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("requestNodes")
	void sendGivesTimeoutWithTheFieldOfTheNodeWhenARequestNodeHas2SecondsAndTheResponseNeeds5(String form,
			String header) {
		externalSystem.stubFor(get(ITEMS).willReturn(json(BODY).withFixedDelay(5_000)));
		NodeInput getItems = node(ALIAS, """
				{ "type": "request", "method": "GET", "url": "%s/items", "request": { "header": { "X-Value": "%s" } } }
				""".formatted(systemUrl(), header));

		NodeResult result = send(action,
				preparedOperation(action, withTimeLimit(withSecretVariable(getItems, "token", systemUrl()), 2)), List.of(),
				new FakeRunValues().withValue("{#global.team}", "blue")
					.withSecret("{#global.token}", "Secret-" + UUID.randomUUID()),
				null, secrets);

		assertEndedByTheNode("in 2 seconds", result);
	}

	static Stream<Arguments> requestNodes() {
		return Stream.of(arguments("only fixed values", "blue"), arguments("a reference", "{#global.team}"),
				arguments("a secret global variable", "{#global.token}"));
	}

	@Test
	void sendGivesDoneOnlyToTheNodeWithItsOwnTimeLimitWhenTheConnectorHas1SecondAndTheResponseNeeds3() {
		externalSystem.stubFor(get(ITEMS).willReturn(json(BODY).withFixedDelay(3_000)));
		NodeInput withoutTheField = getItems("\"request\": {}", aConnectorWith(1));

		NodeResult ofTheNode = execute(withTimeLimit(withoutTheField, 20));
		NodeResult ofTheConnector = execute(withoutTheField);

		assertEquals(BODY, assertInstanceOf(NodeResult.Done.class, ofTheNode).response().body());
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, ofTheConnector);
		assertAll("the message: " + failed.message(), () -> assertEquals(NodeErrorCode.TIMEOUT, failed.code()),
				() -> assertTrue(failed.message().contains("in 1 seconds"), "the time limit of the connector"),
				() -> assertTrue(failed.message().contains("the time limit of the connector"), "its place"),
				() -> assertFalse(failed.message().contains("timeoutSeconds"), "no field that the node does not have"));
	}

	@Test
	void sendGivesTimeoutWithTheFieldOfTheNodeWhenOnlyTheSecondPageNeedsMoreTimeThanTheNodeHas() {
		answerThePage("0", json("{ \"items\": [ 1, 2 ], \"total\": 3 }"));
		answerThePage("2", json("{ \"items\": [ 3 ], \"total\": 3 }").withFixedDelay(8_000));

		NodeResult result = execute(withTimeLimit(getItems("\"request\": { \"query\": { \"startAt\": 0 } }",
				aConnectorWith(10).withPagination(BY_OFFSET)), 4));

		assertEndedByTheNode("in 4 seconds", result);
		assertEquals(List.of("GET /items?startAt=0", "GET /items?startAt=2"), requestsAtTheExternalSystem());
	}

	/// More than 1 node uses the value of the login, so the login must have the time limit of the connector.
	@Test
	void sendGivesTheTimeoutOfTheRequestAndNotOfTheLoginWhenBothNeedMoreTimeThanTheNodeHas() {
		externalSystem.stubFor(post("/login").willReturn(json("{ \"token\": \"%s\" }".formatted(UUID.randomUUID()))
			.withFixedDelay(6_000)));
		externalSystem.stubFor(get(ITEMS).willReturn(json(BODY).withFixedDelay(8_000)));

		NodeResult result = execute(withTimeLimit(
				getItems("\"request\": { \"header\": { \"Authorization\": \"{bearer}\" } }", aConnectorWith(20)), 4));

		assertEndedByTheNode("in 4 seconds", result);
		assertEquals(List.of("POST /login", "GET /items"), requestsAtTheExternalSystem());
	}

	private static void assertEndedByTheNode(String timeLimit, NodeResult result) {
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll("the message: " + failed.message(), () -> assertEquals(NodeErrorCode.TIMEOUT, failed.code()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertTrue(failed.message().contains(timeLimit), "the time limit of the node"),
				() -> assertTrue(failed.message().contains("timeoutSeconds"), "the field of the node"),
				() -> assertFalse(failed.message().contains("connector"), "no connector"));
	}

	private NodeResult execute(NodeInput node) {
		return send(action, preparedOperation(action, node), List.of(), aRun(), secrets);
	}

	private static NodeInput getItems(String fields, NodeConnectorFixture connector) {
		return node(ALIAS, operationOf("GET", "{url}/items", fields), connector.build());
	}

	private static NodeConnectorFixture aConnectorWith(int seconds) {
		return NodeConnectorFixture.aConnector(systemUrl())
			.withLimits(new RequestLimits(Duration.ofSeconds(seconds), true, ResponseFixture.MB));
	}

	private static void answerThePage(String start, ResponseDefinitionBuilder response) {
		externalSystem.stubFor(
				get(urlPathEqualTo(ITEMS)).withQueryParam("startAt", equalTo(start)).willReturn(response));
	}

	private static ResponseDefinitionBuilder json(String body) {
		return aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body);
	}

	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()))
			.stream()
			.map(request -> request.getMethod() + " " + request.getUrl())
			.toList();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
