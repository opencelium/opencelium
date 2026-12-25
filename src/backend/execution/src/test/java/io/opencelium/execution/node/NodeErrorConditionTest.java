package io.opencelium.execution.node;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.aRun;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.send;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The error conditions of the operation of the invoker that an {@code operation} node names, for a response with a status
 * code {@code 2XX}. The conditions of the exact status code apply, else the ones of the range {@code 2XX}, else the ones
 * of {@code default}. An applying condition gives a failed request with the full response.
 * <p>
 * The evaluation has the limits of the run. A response that the conditions cannot read because of a limit gives a failed
 * request too, because the engine cannot know that the request succeeded.
 * <p>
 * The external system is a WireMock server on the loopback address, which gives each request the answer of the test.
 */
class NodeErrorConditionTest {

	private static final String ALIAS = "getPrivate_1";

	private static final String JSON = "application/json";

	/** The default limits of a run, but with 1 second for a path. */
	private static final PathLimits LIMITS = new PathLimits(20, 1, 1000);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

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
	void forgetTheAnswers() {
		externalSystem.resetAll();
	}

	@Test
	void sendGivesErrorConditionWithItsPathAndTheResponseWhenAConditionOfTheOperationAppliesToTheStatusCode200() {
		answer(200, JSON, "{ \"error\": \"locked\", \"id\": 4711 }");
		NodeConnectorFixture connector = aConnector().withResponses(response("200", exists("body.$.error")));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				send(action, preparedOperation(action, node(ALIAS, operationOf("GET", systemUrl() + "/private", """
						"request": { "header": { "X-Value": "{credentials}" } }"""), connector.build())), List.of(37, 2),
						aRun(), FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID())));

		assertAll(() -> assertEquals("getPrivate_1", failed.alias()), () -> assertEquals(List.of(37, 2), failed.round()),
				() -> assertEquals("/draft/nodes/getPrivate_1", failed.path()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertEquals(NodeErrorCode.ERROR_CONDITION, failed.code()),
				() -> assertEquals(200, failed.statusCode()),
				() -> assertEquals("An error condition of the request of the node getPrivate_1 applies at body.$.error."
						+ " Examine the request in the workflow and the values of team and password.", failed.message()),
				() -> assertEquals("{ \"error\": \"locked\", \"id\": 4711 }", failed.response().body()),
				() -> assertEquals(List.of(JSON), failed.response().headers().get("Content-Type")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("applyingConditions")
	void sendGivesErrorConditionWhenAConditionOfTheResponseOfTheOperationApplies(String description,
			List<Response> responses, int statusCode, String contentType, String body) {
		answer(statusCode, contentType, body);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, sendWith(responses));

		assertAll(() -> assertEquals(NodeErrorCode.ERROR_CONDITION, failed.code()),
				() -> assertEquals(statusCode, failed.statusCode()),
				() -> assertEquals(body, failed.response().body()));
	}

	/** Each argument: a description, the responses of the operation, and the status code, the media type and the body. */
	static Stream<Arguments> applyingConditions() {
		return Stream.of(
				arguments("no value at the path of exists: false",
						List.of(response("200", new ErrorCondition("body.$.id", false, null, null))), 200, JSON, "{}"),
				arguments("the text of equals at the path",
						List.of(response("200", new ErrorCondition("body.$.state", null, "failed", null))), 200, JSON,
						"{ \"state\": \"failed\" }"),
				arguments("the text of contains in 1 of the values",
						List.of(response("200", new ErrorCondition("body.$.states[*]", null, null, "fail"))), 200, JSON,
						"{ \"states\": [ \"new\", \"it failed\" ] }"),
				arguments("the text of contains in a text body",
						List.of(response("200", new ErrorCondition(null, null, null, "failed"))), 200, "text/plain",
						"The import failed."),
				arguments("a value of a header of a text response",
						List.of(response("200", new ErrorCondition("header.$['X-State']", null, "failed", null))), 200,
						"text/plain", "done"),
				arguments("the second of 2 conditions",
						List.of(response("200", exists("body.$.error"), exists("body.$.warning"))), 200, JSON,
						"{ \"warning\": \"old version\" }"),
				arguments("a condition of the range for the status code 201",
						List.of(response("200"), response("2XX", exists("body.$.error"))), 201, JSON,
						"{ \"error\": \"locked\" }"),
				arguments("a condition of default", List.of(response("404"), response("default", exists("body.$.error"))), 200,
						JSON, "{ \"error\": \"locked\" }"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("conditionsThatDoNotApply")
	void sendGivesDoneWithTheFullResponseWhenNoConditionOfTheResponseApplies(String description,
			List<Response> responses, String contentType, String body) {
		answer(200, contentType, body);

		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, sendWith(responses));

		assertEquals(body, done.response().body());
	}

	/** Each argument: a description, the responses of the operation, and the media type and the body for 200. */
	static Stream<Arguments> conditionsThatDoNotApply() {
		return Stream.of(
				arguments("no value at the path", List.of(response("200", exists("body.$.error"))), JSON, "{ \"id\": 1 }"),
				arguments("a text response with exists: false",
						List.of(response("200", new ErrorCondition("body.$.id", false, null, null))), "text/plain", "done"),
				arguments("the exact status code has no condition",
						List.of(response("200"), response("2XX", exists("body.$.error")),
								response("default", exists("body.$.error"))),
						JSON, "{ \"error\": \"locked\" }"),
				arguments("a condition on a header, and a body with 1,001 levels",
						List.of(response("200", new ErrorCondition("header.$['X-State']", null, "new", null))), JSON,
						ResponseFixture.jsonOfLevels(1_001).body()),
				arguments("no condition, and a body with 1,001 levels", List.of(response("200")), JSON,
						ResponseFixture.jsonOfLevels(1_001).body()));
	}

	/** The invoker can lose the operation after the user made the node, and the request does not need it. */
	@Test
	void sendGivesDoneWhenTheInvokerDoesNotHaveTheOperationOfTheNode() {
		answer(200, JSON, "{ \"error\": \"locked\" }");

		NodeResult result = execute(aConnector().withoutOperation());

		assertEquals("{ \"error\": \"locked\" }", assertInstanceOf(NodeResult.Done.class, result).response().body());
	}

	@Test
	void sendGivesStatusCodeAndNotErrorConditionWhenAConditionOfDefaultAppliesToAResponseWithTheStatusCode404() {
		answer(404, JSON, "{ \"error\": \"no such page\" }");

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				sendWith(List.of(response("default", exists("body.$.error")))));

		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(404, failed.statusCode()));
	}

	/** A connector test reads a JSON body of 1 MB or less, and a run reads 20 MB. */
	@Test
	void sendGivesErrorConditionWhenAConditionAppliesInAJsonBodyAbove1Mb() {
		String body = ResponseFixture.jsonOfBytes(ResponseFixture.MB + 1).body();
		answer(200, JSON, body);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				sendWith(List.of(response("200", new ErrorCondition("body.$.id", null, "4711", null)))));

		assertAll(() -> assertEquals(NodeErrorCode.ERROR_CONDITION, failed.code()),
				() -> assertEquals(1_048_577, failed.response().body().length()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("responsesAboveALimit")
	void sendGivesAboveLimitWithTheStatusCodeAndTheResponseWhenTheConditionsCannotReadIt(String description,
			ErrorCondition condition, String body) {
		answer(200, JSON, body);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				sendWith(List.of(response("200", condition))));

		assertAll(() -> assertEquals(NodeErrorCode.ABOVE_LIMIT, failed.code()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertEquals(200, failed.statusCode()), () -> assertEquals(body, failed.response().body()),
				() -> assertEquals("The error conditions cannot read the response to the request of the node getPrivate_1,"
						+ " because it is above a limit. Examine the request in the workflow and the error conditions in the"
						+ " invoker.", failed.message()));
	}

	/** Each argument: a description, the condition, and the body for the status code 200. */
	static Stream<Arguments> responsesAboveALimit() {
		return Stream.of(
				arguments("1,001 levels", exists("body.$.error"), ResponseFixture.jsonOfLevels(1_001).body()),
				arguments("a number with 1,001 digits", exists("body.$.error"), "{ \"id\": " + "1".repeat(1_001) + " }"),
				arguments("a comparison with a number with 101 digits", exists("body.$[?(@ == 3)]"),
						"[" + "7".repeat(101) + "]"),
				arguments("a path that takes more than 1 second", exists("body." + ResponseFixture.ENDLESS_PATH),
						ResponseFixture.deepArrays().body()));
	}

	/**
	 * Each measure gives 2 MB more. The evaluation measures the memory at every 256th access, so the list is long enough
	 * for more measures than 1 path can have.
	 */
	@Test
	void sendGivesAboveLimitWhenTheConditionsNeedTooMuchMemory() {
		AtomicLong allocated = new AtomicLong();
		answer(200, JSON, "[" + "[1],".repeat(30_000) + "[1]]");

		try (ExecutorService executor = Executors.newSingleThreadExecutor();
				EvaluationThreads threads = new EvaluationThreads(executor,
						() -> allocated.addAndGet(2L * ResponseFixture.MB))) {
			NodeResult result = execute(actionWith(threads), aConnector().withResponses(response("200",
					exists("body.$..error"))));

			assertEquals(NodeErrorCode.ABOVE_LIMIT,
					assertInstanceOf(NodeResult.FailedRequest.class, result).code());
		}
	}

	/** The log can show a record, and a filter of the invoker can name a value that is no text for the log. */
	@Test
	void sendGivesAResultWhoseTextHasNoFilterValueWhenThePathOfTheConditionHasAFilter() {
		answer(200, JSON, "[ { \"key\": \"filter-4711\" } ]");

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				sendWith(List.of(response("200", exists("body.$[?(@.key == 'filter-4711')]")))));

		assertAll(() -> assertTrue(failed.message().contains("filter-4711"), failed.message()),
				() -> assertFalse(failed.toString().contains("filter-4711"), "the filter value in " + failed),
				() -> assertTrue(failed.toString().contains(ALIAS), "the alias in " + failed),
				() -> assertTrue(failed.toString().contains("ERROR_CONDITION"), "the reason in " + failed));
	}

	private NodeResult sendWith(List<Response> responses) {
		return execute(aConnector().withResponses(responses.toArray(Response[]::new)));
	}

	/** Executes the node 1 time, outside a LOOP and without a proxy. */
	private NodeResult execute(NodeConnectorFixture connector) {
		return execute(action, connector);
	}

	private static NodeResult execute(NodeAction action, NodeConnectorFixture connector) {
		return send(action,
				preparedOperation(action,
						node(ALIAS, operationOf(systemUrl() + "/private"), LIMITS, connector.build())),
				List.of(), aRun(), FakeNodeSecrets.none());
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl());
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	/** Each request gets this answer, which also has the header {@code X-State} with the value {@code failed}. */
	private static void answer(int statusCode, String contentType, String body) {
		externalSystem.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(statusCode)
			.withHeader("Content-Type", contentType)
			.withHeader("X-State", "failed")
			.withBody(body)));
	}

}
