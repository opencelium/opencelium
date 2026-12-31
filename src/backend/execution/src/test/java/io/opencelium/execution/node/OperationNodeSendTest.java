package io.opencelium.execution.node;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.login;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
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
 * An {@code operation} node sends the authentication steps that it needs, and then its request with the values of the
 * connector. It needs a step when a placeholder names a step item of it, directly or through a computed item. Each
 * request has the time limit, the TLS certificate check and the proxy of the connector. A failed step gives a failed
 * request with the step ID, and the external system gets no request of the node. A step that the action cannot make gives
 * an incorrect node before the first request, and a failed request with the step ID after another step.
 * <p>
 * The value of an item goes into the request as a text, and no part of it is read again. An incorrect filled field gives an
 * incorrect node before the first request, and a failed request after an authentication step.
 * <p>
 * A node with a reference or an expression gets the values of its execution before the send. They go out as they are, next
 * to the values of the items. An incorrect filled field ends the execution before the send, so nothing goes out and nobody
 * reads a protected value. The result has the filled request, in which a placeholder is still its text.
 * <p>
 * The external system is a WireMock server on the loopback address, which records each request in the order of arrival. It
 * answers {@code POST /login} with the random token of the test, and each other request with the status code 200. The
 * connector and its items are the ones of {@link NodeConnectorFixture}.
 */
class OperationNodeSendTest {

	private static final String ALIAS = "getPrivate_1";

	private static final String NODE = "/draft/nodes/getPrivate_1";

	private static final String PRIVATE_BODY = "{ \"id\": 4711 }";

	private static final String PROXY_USERNAME = "oc-proxy";

	private static final Pagination BY_OFFSET = new Pagination("offset", "startAt", null, null, null, "body.$.items",
			"body.$.total", null);

	/** The filled request of a node whose {@code request} is empty. */
	private static final FilledRequest WITHOUT_VALUES = new FilledRequest(Map.of());

	/** A node whose list starts at a value of the run. */
	private static final String LIST_FROM_THE_VALUE = operationOf("GET", "{url}/private", """
			"request": { "query": { "startAt": "{#getTicket_1.rs.body.$.start}" } }""");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final String token = "Token-" + UUID.randomUUID();

	private final String password = "Password-" + UUID.randomUUID();

	private final FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password", password);

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().dynamicHttpsPort());
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswerTheTokenAnd200() {
		externalSystem.resetAll();
		answer(json(200, PRIVATE_BODY));
		answerTheLogin(json(200, "{ \"token\": \"" + token + "\" }"));
	}

	@Test
	void sendSendsTheLoginFirstAndThenTheRequestWithItsTokenWhenAHeaderNamesTheStepItem() {
		NodeResult result = execute(withHeader("Bearer {token}"), aConnector());

		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, result);
		assertAll(() -> assertEquals(password, requests().getFirst().getHeader("X-Password")),
				() -> assertEquals("Bearer " + token, requests().getLast().getHeader("X-Value")),
				() -> assertEquals(200, done.response().statusCode()),
				() -> assertEquals(List.of("application/json"), done.response().headers().get("Content-Type")),
				() -> assertEquals(PRIVATE_BODY, done.response().body()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfTheStepItem")
	void sendSendsTheLoginFirstAndThenTheTokenWhenTheNodeNamesTheStepItemInAnotherPlace(String place, String path,
			String fields) {
		execute(operationOf("POST", systemUrl() + path, fields), aConnector());

		assertEquals(2, requests().size(), "the number of requests to the external system");
		assertEquals("POST /login", requestsAtTheExternalSystem().getFirst());
		assertTrue(textOf(requests().getLast()).contains(token), "the token in the request of the node");
	}

	/** Each argument: the place of the step item, the URL after the host, and the other fields of the node. */
	static Stream<Arguments> placesOfTheStepItem() {
		return Stream.of(arguments("the URL", "/private/{token}", "\"request\": {}"),
				arguments("a header, through a computed item", "/private", """
						"request": { "header": { "Authorization": "{bearer}" } }"""),
				arguments("the field contentType", "/private", """
						"contentType": "text/plain; note={token}", "request": { "body": "new" }"""),
				arguments("a path parameter", "/private/:id", """
						"request": { "path": { "id": "{token}" } }"""),
				arguments("a query parameter", "/private", """
						"request": { "query": { "key": "{token}" } }"""),
				arguments("a list of a query parameter", "/private", """
						"request": { "query": { "key": [ 7, "{token}" ] } }"""),
				arguments("a JSON body, at each depth", "/private", """
						"request": { "body": { "keys": [ 7, { "key": "a {token}" } ] } }"""),
				arguments("a field of a form", "/private", """
						"contentType": "application/x-www-form-urlencoded",
						"request": { "body": { "keys": [ "{token}" ] } }"""),
				arguments("a text body", "/private", """
						"contentType": "text/plain", "request": { "body": "a {token}" }"""));
	}

	/** A value that is read 1 time for 2 requests stays in the memory while the external system answers the first one. */
	@Test
	void sendReadsTheProtectedValuesForEachRequestWhenTheNodeNeedsAnAuthenticationStep() {
		assertInstanceOf(NodeResult.Done.class, execute(withHeader("{token}"), aConnector()));

		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(2, secrets.protectedReads(), "the reads of the protected values");
	}

	/**
	 * A name of a query parameter and of a body field, an escaped placeholder, and the value of a header that the HTTP
	 * client writes itself name no item.
	 */
	@Test
	void sendSendsOnlyTheRequestOfTheNodeWhenNoValueNamesAStepItem() {
		execute(operationOf("POST", systemUrl() + "/private", """
				"request": { "query": { "{token}": 1 },
				             "header": { "Host": "{token}", "X-Value": "\\\\{token}", "X-Team": "{team}" },
				             "body": { "{token}": "token" } }"""), aConnector());

		assertEquals(List.of("POST /private?%7Btoken%7D=1"), requestsAtTheExternalSystem());
		LoggedRequest received = requests().getFirst();
		assertAll(() -> assertEquals("{token}", received.getHeader("X-Value")),
				() -> assertEquals("blue", received.getHeader("X-Team")),
				() -> assertEquals(JsonFixture.valueOf("{ \"{token}\": \"token\" }"),
						JsonFixture.valueOf(bodyOf(received))));
	}

	/** The step {@code login} names the step item of {@code session}. No request names the item of {@code adminLogin}. */
	@Test
	void sendSendsOnlyTheNeededStepsInTheOrderOfTheStepReferencesWhenAStepNamesAStepItemOfAnotherStep() {
		externalSystem.stubFor(post("/session").willReturn(json(200, "{ \"session\": 4711 }")));
		NodeConnectorFixture connector = aConnector().withPrivateItem("sessionId", "{#session.body.$.session}")
			.withPrivateItem("adminToken", "{#adminLogin.body.$.token}")
			.withSteps(step("adminLogin", "{url}/admin"),
					step("login", "{url}/login", new Header("X-Session", null, "{sessionId}")),
					step("session", "{url}/session", new Header("X-Password", null, "{password}")));

		execute(withHeader("{token}"), connector);

		assertEquals(List.of("POST /session", "POST /login", "GET /private"), requestsAtTheExternalSystem());
		assertEquals("4711", requests().get(1).getHeader("X-Session"));
	}

	/** The step item has no lifetime. */
	@Test
	void sendSendsTheLoginForEachExecutionWhenAPreparedNodeExecutes2Times() {
		PreparedNode prepared = preparedOperation(action,
				node(ALIAS, withHeader("{token}"), aConnector().build()));

		RunKeptValues run = aRun();
		NodeResult first = send(action, prepared, List.of(0), run, secrets);
		NodeResult second = send(action, prepared, List.of(1), run, secrets);

		assertInstanceOf(NodeResult.Done.class, first, "the first execution");
		assertInstanceOf(NodeResult.Done.class, second, "the second execution");
		assertEquals(List.of("POST /login", "GET /private", "POST /login", "GET /private"),
				requestsAtTheExternalSystem());
	}

	/** A response to {@code login} above 100 bytes is too large here. A failed step gives no response. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failedSteps")
	void sendGivesTheStepAndItsReasonAndSendsNoRequestOfTheNodeWhenAnAuthenticationStepFails(String description,
			ResponseDefinitionBuilder answer, Integer statusCode, NodeErrorCode code, String message) {
		answerTheLogin(answer);
		NodeConnectorFixture connector = aConnector().withLimits(new RequestLimits(Duration.ofSeconds(10), true, 100));

		NodeResult result = execute(withHeader("{token}"), connector, List.of(37, 2), new FakeRunValues());

		assertEquals(new NodeResult.FailedRequest(ALIAS, List.of(37, 2), NODE, "login", statusCode, code, message, null,
				withTheHeader("X-Value", "{token}")), result);
		assertEquals(List.of("POST /login"), requestsAtTheExternalSystem());
	}

	/** Each argument: a description, the answer to {@code login}, the status code, the code and the message. */
	static Stream<Arguments> failedSteps() {
		return Stream.of(
				arguments("the status code 403", json(403, "{}"), 403, NodeErrorCode.STATUS_CODE,
						"The request login got the status code 403. Examine the values of url and password."),
				arguments("an error condition", json(200, "{ \"error\": \"locked\", \"token\": 7 }"), 200,
						NodeErrorCode.ERROR_CONDITION, "An error condition of the request login applies at body.$.error."
								+ " Examine the values of url and password."),
				arguments("no value", json(200, "{ \"token\": null }"), 200, NodeErrorCode.NO_VALUE,
						"The response to the request login has no value at body.$.token. Examine the values of url and"
								+ " password."),
				arguments("a body above the size limit of the connector",
						json(200, "{ \"token\": \"" + "x".repeat(100) + "\" }"), 200, NodeErrorCode.TOO_LARGE,
						"The response body of the request login is larger than the size limit. Examine the request in the"
								+ " invoker."),
				arguments("a failure of the connection", aResponse().withFault(Fault.EMPTY_RESPONSE), null,
						NodeErrorCode.NO_CONNECTION, "The request login cannot connect to its host. Examine the host name and"
								+ " the network."));
	}

	@Test
	void sendGivesTimeoutWithTheStepWhenTheResponseToAnAuthenticationStepDoesNotComeInTheTimeLimit() {
		answerTheLogin(json(200, "{}").withFixedDelay(5_000));

		NodeResult result = execute(withHeader("{token}"),
				aConnector().withLimits(new RequestLimits(Duration.ofSeconds(1), true, ResponseFixture.MB)), List.of(),
				new FakeRunValues());

		assertEquals(new NodeResult.FailedRequest(ALIAS, List.of(), NODE, "login", null, NodeErrorCode.TIMEOUT,
				"The request login got no full response from its host in 1 seconds. Examine the host and the time limit of the"
						+ " connector.",
				null, withTheHeader("X-Value", "{token}")), result);
	}

	/**
	 * A line break in a header is not possible, and the item {@code chain1} is above the limit of the computed items. The
	 * empty path parameter gives no error, because the action did not fill the fields of the node yet.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("stepsThatCannotBeMade")
	void sendGivesOnlyIncorrectValueAtTheConnectorAndSendsNoRequestWhenTheEngineCannotMakeTheFirstAuthenticationStep(
			String description, String header, String afterThePassword) {
		NodeConnectorFixture connector = aConnector().withTooManyComputedItemsInSequence()
			.withSteps(step("login", "{url}/login", new Header("X-Password", null, header)));
		PreparedNode prepared = preparedOperation(action, node(ALIAS, operationOf("GET", systemUrl() + "/private/:id", """
				"request": { "path": { "id": "{room}" }, "header": { "X-Value": "{token}" } }"""), connector.build()));

		IncorrectNode result = assertInstanceOf(IncorrectNode.class, send(action, prepared, List.of(), aRun(),
				FakeNodeSecrets.withProtectedValue("password", password + afterThePassword)));

		assertOnlyError(NODE + "/connector", NodeErrorCode.INCORRECT_VALUE, result);
		assertAll(() -> assertFalse(result.toString().contains(password), "the password in " + result),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	/** Each argument: a description, the header of the step, and the text after the random password. */
	static Stream<Arguments> stepsThatCannotBeMade() {
		return Stream.of(arguments("a line break in a header from a value", "{password}", "\r\nX-Admin: 1"),
				arguments("an item above a limit of the computed items", "{password}{chain1}", ""));
	}

	/** The line break in the value of {@code session} is not possible in the header of {@code login}. */
	@Test
	void sendGivesIncorrectValueWithTheStepWhenTheEngineCannotMakeAnAuthenticationStepAfterAnotherOne() {
		String session = "Session-" + UUID.randomUUID();
		externalSystem.stubFor(post("/session")
			.willReturn(json(200, "{ \"session\": " + jsonOf(session + "\r\nX-Admin: 1") + " }")));
		NodeConnectorFixture connector = aConnector().withPrivateItem("sessionId", "{#session.body.$.session}")
			.withSteps(step("session", "{url}/session"),
					step("login", "{url}/login", new Header("X-Session", null, "{sessionId}")));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(withHeader("{token}"), connector));

		assertAll(() -> assertEquals("login", failed.step()),
				() -> assertEquals(NodeErrorCode.INCORRECT_VALUE, failed.code()),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"),
				() -> assertFalse(failed.message().isBlank(), "an empty message"),
				() -> assertFalse(failed.message().contains(session), "the value in " + failed.message()),
				() -> assertEquals(List.of("POST /session"), requestsAtTheExternalSystem()));
	}

	/**
	 * {@code Ymx1ZTo3} is the Base64 form of {@code blue:7}. The item {@code room} has no value, and the names
	 * {@code unknown}, {@code my team} and {@code team} without a closing brace name no item.
	 */
	@ParameterizedTest(name = "[{0}]")
	@MethodSource("headerValues")
	void sendGivesTheExternalSystemTheValueOfEachItemWhenAHeaderHasPlaceholders(String value, String expected) {
		execute(withHeader(value), aConnector().withPrivateItem("greeting", "Team {team}!"));

		assertEquals(expected, onlyRequest().getHeader("X-Value"));
	}

	/** Each argument: the value of the header in the node, and the received value. */
	static Stream<Arguments> headerValues() {
		return Stream.of(arguments("{team}", "blue"), arguments("Team {team}, room [{room}]", "Team blue, room []"),
				arguments("{greeting}", "Team blue!"), arguments("{encodedTeam}", "Ymx1ZTo3"),
				arguments("{unknown} {my team} {team", "{unknown} {my team} {team"),
				arguments("\\{team} {team}", "{team} blue"), arguments("\\\\{team}", "\\{team}"),
				arguments("C:\\temp \\{unknown} a\\:b", "C:\\temp \\{unknown} a\\:b"));
	}

	@Test
	void sendGivesTheExternalSystemTheProtectedValueWhenAHeaderNamesItDirectlyOrThroughAComputedItem() {
		execute(withHeader("{password} {credentials}"), aConnector());

		assertEquals(password + " blue:" + password, onlyRequest().getHeader("X-Value"));
	}

	/** Each value has the form of a placeholder of an existing item or of an escape. */
	@Test
	void sendReadsNoPlaceholderInAValueWhenTheValueOfAnItemOrOfAStepHasItsForm() {
		answerTheLogin(json(200, "{ \"token\": \"{password}\" }"));

		execute(operationOf("POST", systemUrl() + "/private", """
				"request": { "header": { "X-Value": "{token}", "X-Bearer": "{bearer}", "X-Team": "{team}" },
				             "body": { "team": "{team}", "note": "a {token}" } }"""),
				aConnector().withPublicItem("team", "\\{room} {password}"));

		LoggedRequest received = requests().getLast();
		assertAll(() -> assertEquals("{password}", received.getHeader("X-Value")),
				() -> assertEquals("Bearer {password}", received.getHeader("X-Bearer")),
				() -> assertEquals("\\{room} {password}", received.getHeader("X-Team")),
				() -> assertEquals(Map.of("team", "\\{room} {password}", "note", "a {password}"),
						JsonFixture.valueOf(bodyOf(received))));
	}

	@Test
	void sendKeepsATextWithAPlaceholderATextWhenTheValueOfTheItemIsANumberOrHasACharacterOfJson() {
		execute(operationOf("POST", systemUrl() + "/private", """
				"request": { "body": { "id": "{team}", "count": 7, "parts": [ "{team}", { "note": "a{team}" } ],
				                       "quote": "{quote}", "plain": "{unknown}" } }"""),
				aConnector().withPublicItem("team", "7").withPublicItem("quote", "a\"b\\c"));

		assertEquals(JsonFixture.valueOf("""
				{ "id": "7", "count": 7, "parts": [ "7", { "note": "a7" } ], "quote": "a\\"b\\\\c",
				  "plain": "{unknown}" }"""), JsonFixture.valueOf(bodyOf(onlyRequest())));
	}

	/** The item {@code part} has the value {@code a&b=c d}, and the item {@code form} the media type of a form. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("formAndTextBodies")
	void sendGivesTheExternalSystemTheBodyInTheFormatOfTheFilledContentTypeWhenTheBodyHasAPlaceholder(
			String contentType, String body, String expectedMediaType, String expectedBody) {
		execute(operationOf("POST", systemUrl() + "/private",
				"\"contentType\": " + jsonOf(contentType) + ", \"request\": { \"body\": " + body + " }"),
				aConnector().withPublicItem("part", "a&b=c d")
					.withPublicItem("form", "application/x-www-form-urlencoded"));

		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals(expectedBody, bodyOf(received)),
				() -> assertEquals(expectedMediaType, received.getHeader("Content-Type")));
	}

	/** Each argument: the field {@code contentType}, the body, the received media type and the received body. */
	static Stream<Arguments> formAndTextBodies() {
		return Stream.of(
				arguments("application/x-www-form-urlencoded", "{ \"subject\": \"{part}\", \"tags\": [ \"{team}\", 7 ] }",
						"application/x-www-form-urlencoded", "subject=a%26b%3Dc+d&tags=blue&tags=7"),
				arguments("{form}", "{ \"team\": \"{team}\" }", "application/x-www-form-urlencoded", "team=blue"),
				arguments("text/plain; team={team}", "\"Team {team}\"", "text/plain; team=blue", "Team blue"));
	}

	/** Only the value of the item {@code mediaType} gives the format, so the preparation finds no error. */
	@ParameterizedTest(name = "{0} at {2}")
	@MethodSource("mediaTypesThatDoNotFit")
	void sendGivesTheErrorOfTheFormatAndOfAFixedBodyAndSendsNoRequestWhenAnItemGivesTheMediaType(String mediaType,
			String fields, String field, NodeErrorCode code) {
		NodeResult result = execute(operationOf("POST", systemUrl() + "/private", fields),
				aConnector().withPublicItem("mediaType", mediaType));

		assertOnlyError(NODE + "/" + field, code, assertInstanceOf(IncorrectNode.class, result));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/**
	 * Each argument: the media type, the other fields of the node, the field with the error, and the code. A form needs an
	 * object as its body.
	 */
	static Stream<Arguments> mediaTypesThatDoNotFit() {
		String inTheField = """
				"contentType": "{mediaType}", "request": { "body": "Router 7" }""";
		String inTheHeader = """
				"request": { "header": { "Content-Type": "{mediaType}" }, "body": "Router 7" }""";
		return Stream.of(arguments("application/xml", inTheField, "contentType", NodeErrorCode.UNKNOWN_FORMAT),
				arguments("application/x-www-form-urlencoded", inTheField, "request/body", NodeErrorCode.WRONG_TYPE),
				arguments("application/xml", inTheHeader, "request/header/Content-Type", NodeErrorCode.UNKNOWN_FORMAT),
				arguments("application/x-www-form-urlencoded", inTheHeader, "request/body", NodeErrorCode.WRONG_TYPE));
	}

	/** The public item {@code url} is the URL of the external system with the path {@code /api v2}. */
	@Test
	void sendPutsTheUrlOfTheConnectorBeforeThePathWhenThePublicUrlHasAPathWithASpace() {
		NodeResult result = execute(operationOf("{url}/private"),
				aConnector().withPublicItem("url", systemUrl() + "/api v2"));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals("/api%20v2/private", onlyRequest().getUrl());
	}

	@ParameterizedTest(name = "{1} with the value {0}")
	@MethodSource("urlValues")
	void sendEncodesOnlyTheCharactersThatAUrlDoesNotPermitAndANumberSignOfAValueWhenTheUrlHasAPlaceholder(
			String value, String path, String expected) {
		execute(operationOf(systemUrl() + path), aConnector().withPublicItem("part", value));

		assertEquals(expected, onlyRequest().getUrl());
	}

	/** Each argument: the value of the item {@code part}, the URL after the host, and the received URL. */
	static Stream<Arguments> urlValues() {
		return Stream.of(arguments("a b", "/private/{part}", "/private/a%20b"),
				arguments("a/b?state=new", "/private/{part}", "/private/a/b?state=new"),
				arguments("a#b", "/private/{part}/c", "/private/a%23b/c"),
				arguments("a", "/private/{part}#top", "/private/a"),
				arguments("a%2Fb/100%", "/private/{part}", "/private/a%2Fb/100%25"),
				arguments(":id", "/private/{part}", "/private/:id"),
				arguments("{team}", "/private/{part}", "/private/%7Bteam%7D"),
				arguments("a\\:b", "/private/{part}", "/private/a%5C:b"),
				arguments("a", "/private/\\{part}/7\\:close", "/private/%7Bpart%7D/7:close"),
				arguments("a", "/private/{unknown}", "/private/%7Bunknown%7D"));
	}

	@Test
	void sendEncodesTheValueInFullWhenAPathParameterOrAQueryParameterNamesTheItem() {
		execute(operationOf("GET", systemUrl() + "/private/:id", """
				"request": { "path": { "id": "{part}" },
				             "query": { "key": "{part}", "room": "{room}", "note": "{unknown}" } }"""),
				aConnector().withPublicItem("part", "a/b?c&d#e f:g"));

		assertEquals("/private/a%2Fb%3Fc%26d%23e%20f%3Ag?key=a%2Fb%3Fc%26d%23e%20f%3Ag&room=&note=%7Bunknown%7D",
				onlyRequest().getUrl());
	}

	/**
	 * The item {@code tenant:id} has the value {@code north}, and no item has the name {@code region:id}. An escaped
	 * placeholder is a text, so it hides no name.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithNames")
	void sendGivesEachNameOfThePathItsValueWhenOnlyThePlaceholdersOfTheUrlHideAName(String path, String values,
			String expected) {
		execute(operationOf("GET", systemUrl() + path, "\"request\": { \"path\": " + values + " }"),
				aConnector().withPublicItem("tenant:id", "north"));

		assertEquals(expected, onlyRequest().getUrl());
	}

	/** Each argument: the URL after the host, the path parameters, and the received URL. */
	static Stream<Arguments> urlsWithNames() {
		return Stream.of(arguments("/private/{tenant:id}", "{}", "/private/north"),
				arguments("/private/{tenant:id}/:id", "{ \"id\": 7 }", "/private/north/7"),
				arguments("/private/{region:id}", "{}", "/private/%7Bregion:id%7D"),
				arguments("/private/{tenant/:id", "{ \"id\": 7 }", "/private/%7Btenant/7"),
				arguments("/private/{my tenant:id}", "{ \"id\": 7 }", "/private/%7Bmy%20tenant7%7D"),
				arguments("/private/\\{tenant:id}", "{ \"id\": 7 }", "/private/%7Btenant7%7D"));
	}

	/** The item {@code room} has no value, and an empty text is no part of a path. */
	@Test
	void sendGivesTheErrorsOfAllFilledFieldsAndSendsNoRequestWhenTheNodeNeedsNoAuthenticationStep() {
		FakeNodeSecrets withALineBreak = FakeNodeSecrets.withProtectedValue("password", password + "\r\nX-Admin: 1");
		PreparedNode prepared = preparedOperation(action, node(ALIAS, operationOf("GET", systemUrl() + "/private/:id", """
				"request": { "path": { "id": "{room}" }, "header": { "X-Password": "{password}", "X-Team": "{team}" } }"""),
				aConnector().build()));

		IncorrectNode result = assertInstanceOf(IncorrectNode.class,
				send(action, prepared, List.of(), aRun(), withALineBreak));

		assertEquals(List.of(NODE + "/request/path/id INCORRECT_VALUE",
				NODE + "/request/header/X-Password INCORRECT_VALUE"), placesOf(result));
		assertAll(() -> assertFalse(result.toString().contains(password), "the password in " + result),
				() -> assertEquals(0, withALineBreak.proxyReads(), "the reads of the proxy"),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	/** The path parameter comes before the header, so it gives the first error. */
	@Test
	void sendGivesAFailedRequestWithTheFirstErrorWhen2FilledFieldsAreIncorrectAfterAnAuthenticationStep() {
		answerTheLogin(json(200, "{ \"token\": \"a\\nb\" }"));

		NodeResult result = execute(operationOf("GET", systemUrl() + "/private/:id", """
				"request": { "path": { "id": "{room}" }, "header": { "Authorization": "{token}" } }"""), List.of(37, 2),
				new FakeRunValues());

		assertEquals(new NodeResult.FailedRequest(ALIAS, List.of(37, 2), NODE, null, null, NodeErrorCode.INCORRECT_VALUE,
				"The path parameter id of the node getPrivate_1 cannot be empty, \".\" or \"..\". Set another value in the"
						+ " workflow.",
				null,
				new FilledRequest(
						Map.of("path", Map.of("id", "{room}"), "header", Map.of("Authorization", "{token}")))), result);
		assertEquals(List.of("POST /login"), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesIncorrectValueAtTheFieldWhenItNamesAnItemAboveALimitOfTheComputedItems() {
		NodeResult result = execute(withHeader("{chain1}"), aConnector().withTooManyComputedItemsInSequence());

		assertEquals(List.of(NODE + "/request/header/X-Value INCORRECT_VALUE"),
				placesOf(assertInstanceOf(IncorrectNode.class, result)));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesAFailedRequestWithIncorrectValueWhenAnItemIsAboveALimitOfTheComputedItemsAfterAnAuthenticationStep() {
		NodeResult result = execute(withHeader("{token}{chain1}"), aConnector().withTooManyComputedItemsInSequence());

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.INCORRECT_VALUE, failed.code()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"),
				() -> assertEquals(List.of("POST /login"), requestsAtTheExternalSystem()));
	}

	/** The value has 1,500,000 characters of 3 bytes, so the encoded URL is above 10,485,760 characters. */
	@Test
	void sendGivesIncorrectValueAtTheUrlWhenOnlyTheEncodedValueGoesAboveTheLimit() {
		NodeResult result = execute(operationOf(systemUrl() + "/private?part={part}"),
				aConnector().withPublicItem("part", "\u20ac".repeat(1_500_000)));

		assertEquals(List.of(NODE + "/url INCORRECT_VALUE"), placesOf(assertInstanceOf(IncorrectNode.class, result)));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/**
	 * The list has 2,000 times the value with 6,000 characters, so the query is above 10,485,760 characters. The incorrect
	 * header after it has no error, because the field that goes above the limit is the last one that the action examines.
	 */
	@Test
	void sendGivesIncorrectValueOnlyForTheFieldThatGoesAboveTheLimitWhenAListRepeatsAnItem() {
		String repeated = "\"{part}\", ".repeat(1_999) + "\"{part}\"";
		NodeResult result = execute(operationOf("GET", systemUrl() + "/private",
				"\"request\": { \"query\": { \"tag\": [ " + repeated + " ] }, \"header\": { \"X-Team\": \"{team}\" } }"),
				aConnector().withPublicItem("part", "a".repeat(6_000)).withPublicItem("team", "blue\r\n"));

		assertEquals(List.of(NODE + "/request/query/tag INCORRECT_VALUE"),
				placesOf(assertInstanceOf(IncorrectNode.class, result)));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** The host is in no message, also when the public URL gives it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("itemsInTheMessage")
	void sendGivesStatusCodeWithTheResponseAndTheNamesOfTheItemsWhenTheStatusCodeIs404(String description,
			String fields, String repair) {
		answer(json(404, "{ \"error\": \"no such page\" }").withHeader("X-Request-Id", "r-17"));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(operationOf("GET", systemUrl() + "/private", fields), aConnector()));

		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertEquals(404, failed.statusCode()),
				() -> assertEquals("The request of the node getPrivate_1 got the status code 404. " + repair,
						failed.message()),
				() -> assertEquals("{ \"error\": \"no such page\" }", failed.response().body()),
				() -> assertEquals(List.of("r-17"), failed.response().headers().get("X-Request-Id")));
	}

	/** Each argument: a description, the other fields of the node, and the end of the message. */
	static Stream<Arguments> itemsInTheMessage() {
		return Stream.of(arguments("no item", "\"request\": {}", "Examine the request in the workflow."),
				arguments("2 items", """
						"request": { "header": { "X-Team": "{team}", "X-Password": "{password}" } }""",
						"Examine the request in the workflow and the values of team and password."),
				arguments("2 items through a computed item", """
						"request": { "header": { "X-Value": "{credentials}" } }""",
						"Examine the request in the workflow and the values of team and password."));
	}

	@Test
	void sendGivesNoConnectionWithoutTheHostInTheMessageWhenNoServerListensOnThePort() throws IOException {
		String closedSystem = "http://127.0.0.1:" + aClosedPort();

		NodeResult result = execute(operationOf(closedSystem + "/private"), NodeConnectorFixture.aConnector(closedSystem),
				List.of(), new FakeRunValues());

		assertEquals(new NodeResult.FailedRequest(ALIAS, List.of(), NODE, null, null, NodeErrorCode.NO_CONNECTION,
				"The request of the node getPrivate_1 cannot connect to its host. Examine the host name and the network.",
				null, WITHOUT_VALUES), result);
	}

	@Test
	void sendGivesTimeoutWhenTheResponseDoesNotComeInTheTimeLimitOfTheConnector() {
		answer(json(200, PRIVATE_BODY).withFixedDelay(5_000));

		NodeResult result = execute(operationOf(systemUrl() + "/private"),
				aConnector().withLimits(new RequestLimits(Duration.ofSeconds(2), true, ResponseFixture.MB)), List.of(),
				new FakeRunValues());

		assertEquals(new NodeResult.FailedRequest(ALIAS, List.of(), NODE, null, null, NodeErrorCode.TIMEOUT,
				"The request of the node getPrivate_1 got no full response from its host in 2 seconds. Examine the host and"
						+ " the time limit of the connector.",
				null, WITHOUT_VALUES), result);
	}

	/** The TLS certificate of the external system is self-signed, so the trust store refuses it. */
	@Test
	void sendGivesTlsWhenTheConnectorHasTheTlsCertificateCheckAndTheTrustStoreRefusesTheCertificate() {
		NodeResult result = execute(operationOf(httpsUrl() + "/private"), NodeConnectorFixture.aConnector(httpsUrl()),
				List.of(), new FakeRunValues());

		assertEquals(new NodeResult.FailedRequest(ALIAS, List.of(), NODE, null, null, NodeErrorCode.TLS,
				"The TLS connection of the request of the node getPrivate_1 to its host failed. Examine the TLS certificate"
						+ " of the host and the TLS certificate check of the connector.",
				null, WITHOUT_VALUES), result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	@Test
	void sendSendsTheLoginAndTheRequestWhenTheConnectorHasNoTlsCertificateCheck() {
		NodeResult result = execute(operationOf("GET", httpsUrl() + "/private", """
				"request": { "header": { "X-Value": "{token}" } }"""), NodeConnectorFixture.aConnector(httpsUrl())
			.withLimits(new RequestLimits(Duration.ofSeconds(10), false, ResponseFixture.MB)));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
	}

	/** The limit of 100 bytes of the connector is only for a response to an authentication step. */
	@Test
	void sendGivesDoneWithTheFullResponseWhenItIsAboveTheSizeLimitOfTheConnectorAndBelowTheOneOfTheRun() {
		answer(aResponse().withStatus(200).withBody("x".repeat(2_000)));

		NodeResult result = execute(operationOf(systemUrl() + "/private"),
				aConnector().withLimits(new RequestLimits(Duration.ofSeconds(10), true, 100)));

		assertEquals(2_000, assertInstanceOf(NodeResult.Done.class, result).response().body().length());
	}

	@Test
	void sendGivesTooLargeWhenTheResponseIsAboveTheSizeLimitOfTheRunAndBelowTheOneOfTheConnector() {
		answer(aResponse().withStatus(200).withBody("x".repeat(ResponseFixture.MB + 1)));
		NodeConnectorFixture connector = aConnector()
			.withLimits(new RequestLimits(Duration.ofSeconds(10), true, 10L * ResponseFixture.MB));

		NodeResult result = send(action, preparedOperation(action, node(ALIAS, operationOf(systemUrl() + "/private"),
				new PathLimits(1, 5, 1000), connector.build())), List.of(), new FakeRunValues(), aRun(), secrets);

		assertEquals(new NodeResult.FailedRequest(ALIAS, List.of(), NODE, null, 200, NodeErrorCode.TOO_LARGE,
				"The response body of the request of the node getPrivate_1 is larger than the size limit. Examine the"
						+ " request in the workflow.",
				null, WITHOUT_VALUES), result);
	}

	/** The request client zeroes the proxy password after each send, so each request needs a new one. */
	@Test
	void sendSendsTheLoginAndTheRequestThroughTheProxyWithItsPasswordWhenTheConnectorHasAProxy() {
		String proxyPassword = "Proxy-" + UUID.randomUUID();
		try (TestProxy proxy = new TestProxy()) {
			proxy.requireCredentials(PROXY_USERNAME, proxyPassword);
			FakeNodeSecrets withAProxy = new FakeNodeSecrets(Map.of("password", password),
					() -> Optional.of(proxyOf(proxy, proxyPassword)));

			NodeResult result = send(action,
					preparedOperation(action, node(ALIAS, withHeader("{token}"), aConnector().build())), List.of(), aRun(),
					withAProxy);

			assertInstanceOf(NodeResult.Done.class, result);
			String authorization = TestProxy.basicAuthorization(PROXY_USERNAME, proxyPassword);
			assertEquals(List.of(new ProxyRequest("POST", systemUrl() + "/login", authorization),
					new ProxyRequest("GET", systemUrl() + "/private", authorization)), proxy.requests());
			assertEquals(2, withAProxy.proxyReads(), "the reads of the proxy");
		}
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsThatTheProxyRefuses")
	void sendGivesProxyAndTheExternalSystemGetsNoRequestWhenTheProxyRefusesTheRequest(String value, String step,
			String message) {
		try (TestProxy proxy = new TestProxy()) {
			proxy.requireCredentials(PROXY_USERNAME, "Proxy-" + UUID.randomUUID());
			FakeNodeSecrets withAnIncorrectPassword = new FakeNodeSecrets(Map.of("password", password),
					() -> Optional.of(proxyOf(proxy, "Other-" + UUID.randomUUID())));

			NodeResult result = send(action,
					preparedOperation(action, node(ALIAS, withHeader(value), aConnector().build())), List.of(),
					new FakeRunValues(), aRun(), withAnIncorrectPassword);

			assertEquals(new NodeResult.FailedRequest(ALIAS, List.of(), NODE, step, null, NodeErrorCode.PROXY, message,
					null, withTheHeader("X-Value", value)), result);
			assertEquals(List.of(), requestsAtTheExternalSystem());
		}
	}

	/** Each argument: the header of the node, the step that the proxy refuses, and the message. */
	static Stream<Arguments> requestsThatTheProxyRefuses() {
		return Stream.of(
				arguments("{team}", null, "The request of the node getPrivate_1 cannot go through the proxy. Examine the"
						+ " proxy of the connector."),
				arguments("{token}", "login", "The request login cannot go through the proxy. Examine the proxy of the"
						+ " connector."));
	}

	@Test
	void sendGivesTheExternalSystemTheValuesOfTheRunWithTheirJsonTypeWhenTheNodeHasReferences() {
		FakeRunValues values = new FakeRunValues().withValue("{#getTicket_1.rs.body.$.id}", 4711)
			.withValue("{#getTicket_1.rs.body.$.tags}", List.of("blue", 7))
			.withMissing("{#getTicket_1.rs.body.$.room?}", MissingReason.NO_PLACE)
			.withValue("{team}", "blue");

		NodeResult result = execute(operationOf("POST", "{url}/private/:id", """
				"request": { "path": { "id": "{#getTicket_1.rs.body.$.id}" },
				             "query": { "room": "{#getTicket_1.rs.body.$.room?}", "tag": "{#getTicket_1.rs.body.$.tags}" },
				             "header": { "X-Note": "{team}: {#getTicket_1.rs.body.$.tags}" },
				             "body": { "CI": "{#getTicket_1.rs.body.$.id}", "tags": "{#getTicket_1.rs.body.$.tags}",
				                       "name": { "$oc_expr": "concat({team}, '-', {#getTicket_1.rs.body.$.id})" } } }"""),
				List.of(), values);

		assertInstanceOf(NodeResult.Done.class, result);
		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals("/private/4711?tag=blue&tag=7", received.getUrl()),
				() -> assertEquals("blue: [\"blue\",7]", received.getHeader("X-Note")),
				() -> assertEquals(JsonFixture.valueOf("""
						{ "CI": 4711, "tags": [ "blue", 7 ], "name": "blue-4711" }"""),
						JsonFixture.valueOf(bodyOf(received))));
	}

	/** The items {@code token}, {@code team} and {@code password} have a value, and the node names only {@code token}. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{token}", "\\{token}", "{team} {password}", "{#login.body.$.token}", "{##global} :id" })
	void sendKeepsTheTextOfTheValueAndFillsThePlaceholderOfTheNodeWhenTheValueHasTheFormOfAPlaceholder(String value) {
		execute(operationOf("POST", "{url}/private/:id", """
				"request": { "path": { "id": "{#getTicket_1.rs.body.$.text}" },
				             "query": { "key": "{token}", "text": "{#getTicket_1.rs.body.$.text}" },
				             "header": { "X-Value": "{#getTicket_1.rs.body.$.text}|{token}" },
				             "body": { "text": "{#getTicket_1.rs.body.$.text}",
				                       "note": "{token}|{#getTicket_1.rs.body.$.text}" } }"""),
				List.of(), new FakeRunValues().withValue("{#getTicket_1.rs.body.$.text}", value));

		assertEquals(2, requests().size(), "the number of requests to the external system");
		LoggedRequest received = requests().getLast();
		assertAll(
				() -> assertEquals("/private/" + value, URI.create(received.getAbsoluteUrl()).getPath(),
						"the path after its decoding"),
				() -> assertEquals(List.of(token), received.queryParameter("key").values()),
				() -> assertEquals(List.of(value), received.queryParameter("text").values()),
				() -> assertEquals(value + "|" + token, received.getHeader("X-Value")),
				() -> assertEquals(Map.of("text", value, "note", token + "|" + value),
						JsonFixture.valueOf(bodyOf(received))));
	}

	/**
	 * The item {@code token} has a value, and the node has the path parameter {@code id}. No login goes out, because only
	 * a value of the run has the text of the placeholder.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlTextsOfValues")
	void sendKeepsTheTextOfTheValueInTheUrlWhenItHasTheFormOfAPlaceholderOrOfAPathParameter(String value,
			String expected) {
		execute(operationOf("GET", "{url}/private/{#getTicket_1.rs.body.$.text}/:id", """
				"request": { "path": { "id": 7 } }"""), List.of(),
				new FakeRunValues().withValue("{#getTicket_1.rs.body.$.text}", value));

		assertEquals(expected, onlyRequest().getUrl());
	}

	/** Each argument: the text of the value, and the received URL. */
	static Stream<Arguments> urlTextsOfValues() {
		return Stream.of(arguments("{token}", "/private/%7Btoken%7D/7"), arguments(":id", "/private/:id/7"),
				arguments("{#global.limit}", "/private/%7B%23global.limit%7D/7"));
	}

	/** A quoted text of an expression is no placeholder, and the action reads none in the result. */
	@Test
	void sendSendsOnlyTheRequestOfTheNodeWhenOnlyAQuotedTextOfAnExpressionNamesTheStepItem() {
		execute(operationOf("GET", "{url}/private", """
				"request": { "header": { "X-Value": { "$oc_expr": "concat('{token}', 'a')" } } }"""), List.of(),
				new FakeRunValues());

		assertEquals("{token}a", onlyRequest().getHeader("X-Value"));
	}

	/** Only the send knows the media type. A field of a form does not accept the value, but a JSON body accepts it. */
	@Test
	void sendGivesWrongTypeWhenAFieldOfAFormGetsNullAndAnItemGivesTheMediaType() {
		NodeResult result = execute(withTheMediaTypeOfAnItem(),
				aConnector().withPublicItem("mediaType", "application/x-www-form-urlencoded"), List.of(37),
				new FakeRunValues().withValue("{#getTicket_1.rs.body.$.tag}", null));

		assertOnlyError(NODE + "/request/body/tag", NodeErrorCode.WRONG_TYPE, result);
		assertEquals(List.of(37), errorsOf(result).getFirst().round());
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	@Test
	void sendSendsNullWhenAFieldOfAJsonBodyGetsNullAndAnItemGivesTheMediaType() {
		NodeResult result = execute(withTheMediaTypeOfAnItem(),
				aConnector().withPublicItem("mediaType", "application/json"), List.of(),
				new FakeRunValues().withValue("{#getTicket_1.rs.body.$.tag}", null));

		Object expected = JsonFixture.valueOf("{ \"id\": 7, \"tag\": null }");
		assertEquals(expected, JsonFixture.valueOf(bodyOf(onlyRequest())));
		assertEquals(expected, assertInstanceOf(NodeResult.Done.class, result).filledRequest().parts().get("body"));
	}

	private static String withTheMediaTypeOfAnItem() {
		return operationOf("POST", "{url}/private", """
				"contentType": "{mediaType}", "request": { "body": { "id": 7, "tag": "{#getTicket_1.rs.body.$.tag}" } }""");
	}

	/** A later node reads the text that the external system got, so the backslash of the escape is not in it. */
	@Test
	void sendGivesTheTextOfTheEscapeInTheFilledRequestWhenTheNodeEscapesAPlaceholder() {
		NodeResult result = execute(operationOf("POST", "{url}/private", """
				"request": { "query": { "note": "Use \\\\{token}" }, "header": { "X-Note": "Use \\\\{token}" },
				             "body": { "note": "Use \\\\{token} for {team}" } }"""), List.of(), new FakeRunValues());

		LoggedRequest received = onlyRequest();
		assertEquals("Use {token}", received.getHeader("X-Note"));
		assertEquals(Map.of("note", "Use {token} for blue"), JsonFixture.valueOf(bodyOf(received)));
		assertEquals(
				Map.of("query", Map.of("note", "Use {token}"), "header", Map.of("X-Note", "Use {token}"), "body",
						Map.of("note", "Use {token} for {team}")),
				assertInstanceOf(NodeResult.Done.class, result).filledRequest().parts());
	}

	/** The item {@code team} has the value {@code blue}. */
	@Test
	void sendGivesTheExternalSystemAFormWithItsMediaTypeWhenTheFilledContentTypeIsAForm() {
		FakeRunValues values = new FakeRunValues()
			.withValue("{#getTicket_1.rs.header.$.Location}", "application/x-www-form-urlencoded")
			.withValue("{#getTicket_1.rs.body.$.tags}", List.of("new", 7));

		execute(operationOf("POST", "{url}/private", """
				"contentType": "{#getTicket_1.rs.header.$.Location}",
				"request": { "body": { "team": "{team}", "tag": "{#getTicket_1.rs.body.$.tags}" } }"""), List.of(), values);

		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals("team=blue&tag=new&tag=7", bodyOf(received)),
				() -> assertEquals("application/x-www-form-urlencoded", received.getHeader("Content-Type")));
	}

	/** The external system also answers for the host name {@code localhost}, so a request would arrive there. */
	@Test
	void fillGivesNewAddressAndTheExternalSystemGetsNoRequestWhenAValueGivesTheUrlAnotherHost() {
		NodeResult result = execute(operationOf("GET", "http://{#getTicket_1.rs.body.$.host}/private", """
				"request": { "header": { "Authorization": "{bearer}", "X-Password": "{password}" } }"""), List.of(37),
				new FakeRunValues().withValue("{#getTicket_1.rs.body.$.host}", "localhost:" + externalSystem.port()));

		assertOnlyError(NODE + "/url", NodeErrorCode.NEW_ADDRESS, result);
		assertAll(() -> assertEquals(List.of(), requestsAtTheExternalSystem()),
				() -> assertEquals(0, secrets.protectedReads(), "the reads of the protected values"),
				() -> assertEquals(0, secrets.proxyReads(), "the reads of the proxy"));
	}

	@Test
	void fillGivesThe2ErrorsAndTheExternalSystemGetsNoRequestWhen2FieldsAreIncorrect() {
		NodeResult result = execute(operationOf("POST", "{url}/private/:id", """
				"request": { "path": { "id": "{#getTicket_1.rs.body.$.id}" }, "header": { "Authorization": "{bearer}" },
				             "body": { "CI": "{#createCI_1.rs.body.$.id}" } }"""), List.of(37),
				new FakeRunValues().withValue("{#getTicket_1.rs.body.$.id}", "")
					.withMissing("{#createCI_1.rs.body.$.id}", MissingReason.NO_PLACE));

		assertEquals(List.of(NODE + "/request/path/id INCORRECT_VALUE", NODE + "/request/body/CI MISSING_VALUE"),
				placesOf(result));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** The item {@code room} has no value, so only the send finds that the path parameter is empty. */
	@Test
	void sendGivesTheRoundInTheErrorWhenAFieldWithAPlaceholderIsIncorrect() {
		NodeResult result = execute(operationOf("GET", "{url}/private/:id", """
				"request": { "path": { "id": "{room}" }, "header": { "X-Id": "{#getTicket_1.rs.body.$.id}" } }"""),
				List.of(37, 2), new FakeRunValues().withValue("{#getTicket_1.rs.body.$.id}", 4711));

		assertOnlyError(NODE + "/request/path/id", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(List.of(37, 2), errorsOf(result).getFirst().round());
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** A later node reads the filled request, so it has no value of an item. A header is a text there. */
	@ParameterizedTest(name = "the status code {0}")
	@ValueSource(ints = { 200, 404 })
	void sendGivesTheFilledRequestWithTheValuesAndThePlaceholdersWhenTheExternalSystemAnswers(int statusCode) {
		answer(json(statusCode, PRIVATE_BODY));
		answerTheLogin(json(200, "{ \"token\": \"" + token + "\" }"));

		NodeResult result = execute(operationOf("GET", "{url}/private/:id", """
				"request": { "path": { "id": "{#getTicket_1.rs.body.$.id}" }, "query": { "team": "{team}" },
				             "header": { "Authorization": "Bearer {token}", "X-Id": "{#getTicket_1.rs.body.$.id}" } }"""),
				List.of(37), new FakeRunValues().withValue("{#getTicket_1.rs.body.$.id}", 4711));

		FilledRequest filledRequest = switch (result) {
			case NodeResult.Done done -> done.filledRequest();
			case NodeResult.Divided _ -> throw new AssertionError("The node has no split.");
			case NodeResult.FailedRequest failed -> failed.filledRequest();
			case NodeResult.Stopped _ -> throw new AssertionError("Nothing stops the run.");
			case IncorrectNode incorrect -> throw new AssertionError("The node has errors: " + incorrect.errors());
		};
		assertEquals(JsonFixture.valueOf("""
				{ "path": { "id": 4711 }, "query": { "team": "{team}" },
				  "header": { "Authorization": "Bearer {token}", "X-Id": "4711" } }"""), filledRequest.parts());
		assertEquals("Bearer " + token, requests().getLast().getHeader("Authorization"));
	}

	@Test
	void sendGivesAFailedRequestWithTheRoundAndTheResponseWhenAFilledNodeGetsTheStatusCode404() {
		answer(json(404, "{ \"error\": \"no such page\" }"));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				execute(operationOf("{url}/{#getTicket_1.rs.body.$.id}"), List.of(37, 2),
						new FakeRunValues().withValue("{#getTicket_1.rs.body.$.id}", 4711)));

		assertAll(() -> assertEquals(ALIAS, failed.alias()), () -> assertEquals(List.of(37, 2), failed.round()),
				() -> assertEquals(NODE, failed.path()), () -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(404, failed.statusCode()),
				() -> assertEquals("{ \"error\": \"no such page\" }", failed.response().body()));
	}

	/** The list has 3 array elements, and the page from the number 2 has the last one. */
	@Test
	void sendStartsTheListAtTheValueOfTheRunWhenTheStartValueIsAReference() {
		answer(json(200, "{ \"items\": [ { \"id\": 3 } ], \"total\": 3 }"));

		NodeResult result = execute(LIST_FROM_THE_VALUE, aConnector().withPagination(BY_OFFSET), List.of(),
				new FakeRunValues().withValue("{#getTicket_1.rs.body.$.start}", 2));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of("GET /private?startAt=2"), requestsAtTheExternalSystem());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectStartValues")
	void fillGivesTheErrorOfTheStartValueWhenTheValueOfTheRunIsNoWholeNumberOf0OrMore(Object value,
			NodeErrorCode code) {
		NodeResult result = execute(LIST_FROM_THE_VALUE, aConnector().withPagination(BY_OFFSET), List.of(),
				new FakeRunValues().withValue("{#getTicket_1.rs.body.$.start}", value));

		assertOnlyError(NODE + "/request/query/startAt", code, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: the value of the run, and the code. */
	static Stream<Arguments> incorrectStartValues() {
		return Stream.of(arguments(-1, NodeErrorCode.INCORRECT_VALUE),
				arguments("hidden4711", NodeErrorCode.INCORRECT_VALUE), arguments(true, NodeErrorCode.WRONG_TYPE));
	}

	/** Executes the node 1 time, outside a LOOP and without a proxy. */
	private NodeResult execute(String json, NodeConnectorFixture connector) {
		return send(action, preparedOperation(action, node(ALIAS, json, connector.build())), List.of(), aRun(), secrets);
	}

	/** Fills the node with the values of the run, and sends it when the fill finds no error. */
	private NodeResult execute(String json, List<Integer> round, RunValues values) {
		return execute(json, aConnector(), round, values);
	}

	private NodeResult execute(String json, NodeConnectorFixture connector, List<Integer> round, RunValues values) {
		return send(action, preparedOperation(action, node(ALIAS, json, connector.build())), round, values, aRun(),
				secrets);
	}

	/** @return a node {@code GET /private} with the text as the header {@code X-Value} */
	private static String withHeader(String value) {
		return operationOf("GET", systemUrl() + "/private",
				"\"request\": { \"header\": { \"X-Value\": " + jsonOf(value) + " } }");
	}

	/** @return the filled request of a node that has only this header */
	private static FilledRequest withTheHeader(String name, String value) {
		return new FilledRequest(Map.of("header", Map.of(name, value)));
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl());
	}

	private static RequestProxy proxyOf(TestProxy proxy, String proxyPassword) {
		return new RequestProxy(new ProxyAddress("127.0.0.1", proxy.port()), PROXY_USERNAME,
				proxyPassword.getBytes(StandardCharsets.UTF_8), List.of());
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	private static String httpsUrl() {
		return "https://127.0.0.1:" + externalSystem.httpsPort();
	}

	/** Each request without another answer gets the response. */
	private static void answer(ResponseDefinitionBuilder response) {
		externalSystem.stubFor(any(anyUrl()).willReturn(response));
	}

	private static void answerTheLogin(ResponseDefinitionBuilder response) {
		externalSystem.stubFor(post("/login").willReturn(response));
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	/** @return each request to the external system, in the order of arrival */
	private static List<LoggedRequest> requests() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()));
	}

	/** @return the method, the path and the query of each request, in the order of arrival */
	private static List<String> requestsAtTheExternalSystem() {
		return requests().stream().map(request -> request.getMethod() + " " + request.getUrl()).toList();
	}

	/** The request that the external system got; the assertion fails when it got none or more than 1. */
	private static LoggedRequest onlyRequest() {
		List<LoggedRequest> requests = requests();
		assertEquals(1, requests.size(), "the number of requests to the external system");
		return requests.getFirst();
	}

	private static String bodyOf(LoggedRequest request) {
		return new String(request.getBody(), StandardCharsets.UTF_8);
	}

	/** The URL, the value of each header and the body of the request. */
	private static String textOf(LoggedRequest request) {
		return request.getUrl() + "\n" + request.getHeaders()
			.all()
			.stream()
			.map(header -> String.join(", ", header.values()))
			.collect(Collectors.joining("\n")) + "\n" + bodyOf(request);
	}

	/** A port of the loopback address on which no server listens: a free port, closed again at once. */
	private static int aClosedPort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
			return socket.getLocalPort();
		}
	}

}
