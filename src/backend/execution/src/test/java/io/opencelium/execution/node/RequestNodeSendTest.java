package io.opencelium.execution.node;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A {@code request} node with a fixed URL, fixed headers and a JSON body sends its request, and its result has the full
 * response. A status code outside {@code 2XX}, a response above a limit and a missing connection give a failed request
 * with its code and its message. A failed request also has the response, if it came in full. The status code gives the
 * code before the 2 limits.
 * <p>
 * The external system is a WireMock server on the loopback address with a free port, which records each request. Each
 * test sends the node {@value #ALIAS}, without a proxy.
 */
class RequestNodeSendTest {

	private static final String ALIAS = "createTicket_1";

	private static final String JSON = "application/json";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = new NodeAction(new RequestClient(EVALUATION_THREADS));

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
	void forgetTheRequestsAndAnswer201() {
		externalSystem.resetAll();
		answer(aResponse().withStatus(201));
	}

	/** The URL is as typed: {@code %2F} stays an encoded slash and does not become a part of the path. */
	@Test
	void sendGivesTheExternalSystemTheMethodTheUrlAndTheHeadersOfTheNode() {
		send("""
				{ "type": "request", "name": "Change the ticket", "protocol": "http", "method": "PUT",
				  "url": "SYSTEM/tickets/A%2F4711?notify=no&source=oc",
				  "request": { "header": { "X-Team": "Team blue", "Accept": "application/json" },
				               "body": { "subject": "Router" } } }""".replace("SYSTEM", systemUrl()));

		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals("PUT", received.getMethod().getName()),
				() -> assertEquals("/tickets/A%2F4711?notify=no&source=oc", received.getUrl()),
				() -> assertEquals(List.of("Team blue"), received.header("X-Team").values()),
				() -> assertEquals(List.of("application/json"), received.header("Accept").values()));
	}

	/** The JSON values are compared, so the spaces and the order of the fields are free. A number keeps its digits. */
	@ParameterizedTest(name = "body {index}")
	@ValueSource(strings = { """
			{ "subject": "Störung in Zürich", "priority": 3, "hours": 12.50, "asset": 12345678901234567890,
			  "urgent": true, "closed": false, "room": null, "tags": [ "blue", 7 ], "reporter": { "name": "Ada" } }""",
			"[ { \"id\": 1 }, { \"id\": 2 } ]", "\"Router 7\"", "42" })
	void sendGivesTheExternalSystemTheJsonValueInUtf8WhenTheFormatIsJson(String body) {
		send(postOf("\"request\": { \"body\": " + body + " }"));

		assertEquals(JsonFixture.valueOf(body), JsonFixture.valueOf(bodyOf(onlyRequest())));
	}

	@Test
	void sendGivesTheExternalSystemTheJsonTextNullAndTheMediaTypeWhenTheBodyIsNull() {
		send(postOf("\"request\": { \"body\": null }"));

		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals("null", bodyOf(received)),
				() -> assertEquals(List.of("application/json"), received.header("Content-Type").values()));
	}

	/** The body is JSON in each case, also when the header names another format. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("mediaTypes")
	void sendGivesTheExternalSystemTheMediaTypeThatCountsWhenTheNodeHasABody(String form, String fields,
			String expected) {
		send(postOf(fields));

		LoggedRequest received = onlyRequest();
		assertAll(form, () -> assertEquals(List.of(expected), received.header("Content-Type").values()),
				() -> assertEquals(JsonFixture.valueOf("{ \"id\": 1 }"), JsonFixture.valueOf(bodyOf(received))));
	}

	/** Each argument: a description, the fields of the node, and the received media type. */
	static Stream<Arguments> mediaTypes() {
		return Stream.of(
				arguments("no media type in the node", """
						"request": { "body": { "id": 1 } }""", "application/json"),
				arguments("the field contentType", """
						"contentType": "application/vnd.api+json", "request": { "body": { "id": 1 } }""",
						"application/vnd.api+json"),
				arguments("a field contentType without a format", """
						"contentType": "json", "request": { "body": { "id": 1 } }""", "application/json"),
				arguments("the header, as typed", """
						"request": { "header": { "content-type": "application/json;charset=UTF-8" },
						             "body": { "id": 1 } }""",
						"application/json;charset=UTF-8"),
				arguments("the header, also with a field contentType", """
						"contentType": "application/vnd.api+json",
						"request": { "header": { "Content-Type": "application/merge-patch+json" },
						             "body": { "id": 1 } }""",
						"application/merge-patch+json"),
				arguments("the header with another format than the field contentType", """
						"contentType": "application/json",
						"request": { "header": { "Content-Type": "text/plain" }, "body": { "id": 1 } }""", "text/plain"));
	}

	/** Without a body, the format has no effect. An empty object has no parameter. */
	@ParameterizedTest(name = "node {index}")
	@ValueSource(strings = { "\"name\": \"Read the tickets\"", """
			"contentType": "text/plain", "request": { "path": {}, "query": {} }""" })
	void sendGivesTheExternalSystemNoBodyAndNoMediaTypeWhenTheNodeHasNoBody(String fields) {
		send(postOf(fields));

		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals("", bodyOf(received)),
				() -> assertFalse(received.containsHeader("Content-Type"), "a header Content-Type"));
	}

	/** With the host or the length of the node, the external system would read another request. */
	@Test
	void sendIgnoresTheHeadersOfTheNodeThatTheHttpClientWritesItself() {
		send(postOf("""
				"request": { "header": { "Host": "other.example.net", "content-length": "3", "Connection": "close",
				                         "Expect": "100-continue", "Transfer-Encoding": "chunked", "Upgrade": "h2c" },
				             "body": { "id": 4711 } }"""));

		LoggedRequest received = onlyRequest();
		assertAll(
				() -> assertEquals(List.of("127.0.0.1:" + externalSystem.port()), received.header("Host").values()),
				() -> assertEquals(JsonFixture.valueOf("{ \"id\": 4711 }"), JsonFixture.valueOf(bodyOf(received))),
				() -> assertFalse(valuesOf("Connection", received).contains("close"), "the header Connection"),
				() -> assertFalse(valuesOf("Expect", received).contains("100-continue"), "the header Expect"),
				() -> assertFalse(valuesOf("Transfer-Encoding", received).contains("chunked"),
						"the header Transfer-Encoding"),
				() -> assertFalse(valuesOf("Upgrade", received).contains("h2c"), "the header Upgrade"));
	}

	@Test
	void sendGivesDoneWithTheFullResponseWhenTheStatusCodeIs201() {
		answer(aResponse().withStatus(201)
			.withHeader("Content-Type", JSON)
			.withHeader("Location", "/tickets/4711")
			.withBody("{ \"id\": 4711 }"));

		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, send(aPost()));

		assertAll(() -> assertEquals(201, done.response().statusCode()),
				() -> assertEquals(List.of("/tickets/4711"), done.response().headers().get("Location")),
				() -> assertEquals("{ \"id\": 4711 }", done.response().body()));
	}

	@Test
	void sendGivesAFailedRequestWithStatusCodeAndTheResponseWhenTheStatusCodeIs404() {
		answer(aResponse().withStatus(404)
			.withHeader("Content-Type", JSON)
			.withHeader("X-Request-Id", "r-17")
			.withBody("{ \"error\": \"no such queue\" }"));

		NodeResult result = action.send(action.prepare(node(ALIAS, aPost())), List.of(37, 2), Optional::empty);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals("createTicket_1", failed.alias()),
				() -> assertEquals(List.of(37, 2), failed.round()),
				() -> assertEquals("/draft/nodes/createTicket_1", failed.path()),
				() -> assertEquals(404, failed.statusCode()),
				() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals("The request of the node createTicket_1 got the status code 404. Examine the request"
						+ " in the workflow.", failed.message()),
				() -> assertEquals(404, failed.response().statusCode()),
				() -> assertEquals(List.of("r-17"), failed.response().headers().get("X-Request-Id")),
				() -> assertEquals("{ \"error\": \"no such queue\" }", failed.response().body()));
	}

	@Test
	void sendGivesStatusCodeAndSendsNoSecondRequestWhenTheResponseIsARedirect() {
		answer(aResponse().withStatus(302).withHeader("Location", systemUrl() + "/elsewhere"));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, send(aPost()));

		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(302, failed.statusCode()),
				() -> assertEquals(List.of(systemUrl() + "/elsewhere"), failed.response().headers().get("Location")),
				() -> externalSystem.verify(1, anyRequestedFor(anyUrl())));
	}

	@Test
	void sendGivesNoConnectionWithoutAResponseWhenNoServerListensOnThePort() throws IOException {
		String json = """
				{ "type": "request", "method": "GET", "url": "http://127.0.0.1:%d/tickets" }""".formatted(aClosedPort());

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, send(json));

		assertAll(() -> assertEquals(NodeErrorCode.NO_CONNECTION, failed.code()),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"),
				() -> assertEquals("The request of the node createTicket_1 cannot connect to its host. Examine the host"
						+ " name and the network.", failed.message()));
	}

	/** The prepared node gets a time limit of 2 seconds here, because a test of the 30 seconds is too slow. */
	@Test
	void sendGivesTimeoutWithoutAResponseWhenTheResponseDoesNotComeInTheTimeLimit() {
		answer(aResponse().withStatus(200).withFixedDelay(5_000));
		PreparedNode prepared = action.prepare(node(ALIAS, aPost()));
		PreparedNode with2Seconds = new PreparedNode(prepared.alias(), prepared.path(), prepared.request(),
				new RequestLimits(Duration.ofSeconds(2), true, ResponseFixture.MB));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				action.send(with2Seconds, List.of(), Optional::empty));

		assertAll(() -> assertEquals(NodeErrorCode.TIMEOUT, failed.code()),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"),
				() -> assertEquals("The request of the node createTicket_1 got no full response from its host in 2"
						+ " seconds. Examine the host.", failed.message()));
	}

	@Test
	void sendGivesTooLargeWithoutAResponseWhenTheBodyIsLargerThanTheSizeLimitOfTheRun() {
		answer(aResponse().withStatus(200).withBody("x".repeat(ResponseFixture.MB + 1)));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, sendWithALimitOf1Mb());

		assertAll(() -> assertEquals(NodeErrorCode.TOO_LARGE, failed.code()),
				() -> assertEquals(200, failed.statusCode()),
				() -> assertNull(failed.response(), "the response"),
				() -> assertEquals("The response body of the request of the node createTicket_1 is larger than the size"
						+ " limit. Examine the request in the workflow.", failed.message()));
	}

	@Test
	void sendGivesStatusCodeWithoutAResponseWhenTheBodyOfA404IsLargerThanTheSizeLimitOfTheRun() {
		answer(aResponse().withStatus(404).withBody("x".repeat(ResponseFixture.MB + 1)));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, sendWithALimitOf1Mb());

		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(404, failed.statusCode()),
				() -> assertNull(failed.response(), "the response"),
				() -> assertEquals("The request of the node createTicket_1 got the status code 404. Examine the request"
						+ " in the workflow.", failed.message()));
	}

	@Test
	void sendGivesDoneWithTheFullBodyWhenTheBodyHasExactlyTheSizeLimitOfTheRun() {
		answer(aResponse().withStatus(200).withBody("x".repeat(ResponseFixture.MB)));

		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, sendWithALimitOf1Mb());

		assertEquals(ResponseFixture.MB, done.response().body().length());
	}

	/** A log line can show each of them. */
	@ParameterizedTest(name = "status code {0}")
	@ValueSource(ints = { 201, 404 })
	void sendShowsNoUrlNoHeaderAndNoBodyInTheMessageAndInTheTextFormOfTheNodeAndOfTheResult(int statusCode) {
		String hidden = "Hidden-" + UUID.randomUUID();
		externalSystem.stubFor(any(urlPathEqualTo("/" + hidden)).willReturn(aResponse().withStatus(statusCode)
			.withHeader("X-Session", hidden)
			.withBody("{ \"token\": \"" + hidden + "\" }")));
		PreparedNode prepared = action.prepare(node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "%1$s/%2$s",
				  "request": { "header": { "X-Api-Key": "%2$s" }, "body": { "password": "%2$s" } } }"""
			.formatted(systemUrl(), hidden)));

		NodeResult result = action.send(prepared, List.of(), Optional::empty);

		String message = switch (result) {
			case NodeResult.Done _ -> "";
			case NodeResult.FailedRequest failed -> failed.message();
		};
		assertAll(() -> assertEquals(1, externalSystem.findAll(anyRequestedFor(urlPathEqualTo("/" + hidden))).size()),
				() -> assertFalse(prepared.toString().contains(hidden), "a value in " + prepared),
				() -> assertFalse(result.toString().contains(hidden), "a value in " + result),
				() -> assertFalse(message.contains(hidden), "a value in " + message));
	}

	/** Executes the node 1 time, outside a LOOP and without a proxy. */
	private NodeResult send(String json) {
		return action.send(action.prepare(node(ALIAS, json)), List.of(), Optional::empty);
	}

	private NodeResult sendWithALimitOf1Mb() {
		return action.send(action.prepare(node(ALIAS, aPost(), new PathLimits(1, 5, 1000))), List.of(),
				Optional::empty);
	}

	private static String aPost() {
		return postOf("\"request\": { \"body\": { \"subject\": \"Router\" } }");
	}

	/** @param fields the other fields of the node */
	private static String postOf(String fields) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + systemUrl() + "/tickets\", " + fields
				+ " }";
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	private static void answer(ResponseDefinitionBuilder response) {
		externalSystem.stubFor(any(anyUrl()).willReturn(response));
	}

	/** The request that the external system got; the assertion fails when it got none or more than 1. */
	private static LoggedRequest onlyRequest() {
		List<LoggedRequest> requests = externalSystem.findAll(anyRequestedFor(anyUrl()));
		assertEquals(1, requests.size(), "the number of requests to the external system");
		return requests.getFirst();
	}

	/** @return the values of the header; empty when the request does not have it */
	private static List<String> valuesOf(String header, LoggedRequest request) {
		return request.containsHeader(header) ? request.header(header).values() : List.of();
	}

	private static String bodyOf(LoggedRequest request) {
		return new String(request.getBody(), StandardCharsets.UTF_8);
	}

	/** A port of the loopback address on which no server listens: a free port, closed again at once. */
	private static int aClosedPort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
			return socket.getLocalPort();
		}
	}

}
