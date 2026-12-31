package io.opencelium.execution.node;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A {@code request} node with fixed values sends its request: the method, the URL with its parameters, the headers, and
 * a JSON, form or text body. An incorrect node sends no request. The result has the full response. A status code outside
 * {@code 2XX}, a response above a limit and a missing connection give a failed request with its code and its message. A
 * failed request also has the response, if it came in full. The status code gives the code before the 2 limits.
 * <p>
 * A header can have a secret global variable of the run. The node asks for the secret only at the send. The external system
 * gets it, and the filled request for the later nodes has only a mark in place of all headers.
 * <p>
 * The external system is a WireMock server on the loopback address with a free port, which records each request.
 * WireMock gives each method in upper case, and it reads no request with an unknown charset. So a test about them has a
 * plain server of the JDK as the external system. Each test sends the node {@value #ALIAS}, without a proxy when its
 * name tells nothing else.
 */
class RequestNodeSendTest {

	private static final String ALIAS = "createTicket_1";

	private static final String JSON = "application/json";

	private static final String TOKEN = "{#global.token}";

	private static final String SECRET = "Secret-" + UUID.randomUUID();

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

	@Test
	void sendGivesTheExternalSystemThePathParametersAndTheQueryParametersOfTheNode() {
		send("""
				{ "type": "request", "method": "GET", "url": "SYSTEM/tickets/:ticketId/Router 7?source=oc",
				  "request": { "path": { "ticketId": "a/b" },
				               "query": { "state": "new & open", "tag": [ "blue", 7 ], "room": null } } }"""
			.replace("SYSTEM", systemUrl()));

		LoggedRequest received = onlyRequest();
		assertAll(
				() -> assertEquals("/tickets/a%2Fb/Router%207?source=oc&state=new%20%26%20open&tag=blue&tag=7",
						received.getUrl()),
				() -> assertEquals(List.of("new & open"), received.queryParameter("state").values()),
				() -> assertEquals(List.of("blue", "7"), received.queryParameter("tag").values()));
	}

	/** The first column is the text after the host. The query parameter {@code state} goes before the fragment. */
	@ParameterizedTest(name = "[{0}]")
	@CsvSource(emptyValue = "", textBlock = """
			/tickets#top,           /tickets?state=new
			/tickets#top?at=7,      /tickets?state=new
			/tickets?source=oc#top, /tickets?source=oc&state=new
			'',                     /?state=new
			?source=oc,             /?source=oc&state=new
			//tickets/7,            //tickets/7?state=new
			//,                     //?state=new
			""")
	void sendGivesTheExternalSystemTheQueryParametersAndNoFragmentWhenTheUrlHasAFragmentNoPathOr2SlashesAfterTheHost(
			String afterTheHost, String expected) {
		send("""
				{ "type": "request", "method": "GET", "url": "%s%s", "request": { "query": { "state": "new" } } }"""
			.formatted(systemUrl(), afterTheHost));

		assertEquals(expected, onlyRequest().getUrl());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "PROPFIND", "get", "M-SEARCH" })
	void sendGivesTheExternalSystemTheMethodAsTypedWhenItIsAnotherTokenOfHttp(String method) throws IOException {
		PlainRequest received = receivedByAPlainServer("""
				{ "type": "request", "method": "%s", "url": "SYSTEM/tickets" }""".formatted(method), Optional.empty());

		assertEquals(method, received.method());
	}

	/** The value {@code null} gives no header. A header that the HTTP client writes itself has no effect. */
	@Test
	void sendGivesTheExternalSystemTheTextOfEachHeaderValueWhenTheHeadersHaveOtherValuesThanTexts() {
		send(postOf("""
				"request": { "header": { "X-Priority": 3, "X-Hours": 12.50, "X-Urgent": true, "X-Closed": false,
				                         "X-Max": 1E3, "X-Min": 1E-3, "X-Step": 1E-7, "X-Digits": 1E999,
				                         "X-City": "Zürich\\tNord", "X-Room": null,
				                         "Host": [ "other.example.net" ], "Connection": "close\\r\\nX-Admin: 1" } }"""));

		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals(List.of("3"), valuesOf("X-Priority", received)),
				() -> assertEquals(List.of("12.50"), valuesOf("X-Hours", received)),
				() -> assertEquals(List.of("1000"), valuesOf("X-Max", received)),
				() -> assertEquals(List.of("0.001"), valuesOf("X-Min", received)),
				() -> assertEquals(List.of("0.0000001"), valuesOf("X-Step", received)),
				() -> assertEquals(List.of("1" + "0".repeat(999)), valuesOf("X-Digits", received)),
				() -> assertEquals(List.of("true"), valuesOf("X-Urgent", received)),
				() -> assertEquals(List.of("false"), valuesOf("X-Closed", received)),
				() -> assertEquals(List.of("Zürich\tNord"), valuesOf("X-City", received)),
				() -> assertFalse(received.containsHeader("X-Room"), "a header with the value null"),
				() -> assertEquals(List.of("127.0.0.1:" + externalSystem.port()), valuesOf("Host", received)),
				() -> assertFalse(received.containsHeader("X-Admin"), "a header from the value of another header"));
	}

	@Test
	void prepareGivesTheErrorsAndTheExternalSystemGetsNoRequestWhenTheNodeHas2IncorrectFields() {
		NodePreparationResult result = action.prepare(node(ALIAS, """
				{ "type": "request", "method": "PUT", "url": "SYSTEM/tickets/:ticketId",
				  "request": { "path": { "ticketId": "" }, "header": { "X-Team": "blue\\r\\nX-Admin: 1" } } }"""
			.replace("SYSTEM", systemUrl())));

		assertEquals(List.of("/draft/nodes/createTicket_1/request/path/ticketId INCORRECT_VALUE",
				"/draft/nodes/createTicket_1/request/header/X-Team INCORRECT_VALUE"), placesOf(result));
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void prepareGivesUnknownFormatAndTheExternalSystemGetsNoRequestWhenTheFormatIsXml() {
		NodePreparationResult result = action.prepare(node(ALIAS, postOf("""
				"contentType": "application/xml", "request": { "body": { "subject": "Router" } }""")));

		assertEquals(List.of("/draft/nodes/createTicket_1/contentType UNKNOWN_FORMAT"), placesOf(result));
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("formAndTextBodies")
	void sendGivesTheExternalSystemTheBodyInUtf8WithItsMediaTypeAndItsLengthWhenTheFormatIsAFormOrAText(
			String mediaType, String body, String expected) {
		send(postOf("\"contentType\": \"" + mediaType + "\", \"request\": { \"body\": " + body + " }"));

		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals(expected, bodyOf(received)),
				() -> assertEquals(List.of(mediaType), received.header("Content-Type").values()),
				() -> assertEquals(List.of(String.valueOf(received.getBody().length)),
						valuesOf("Content-Length", received)),
				() -> assertFalse(received.containsHeader("Transfer-Encoding"), "a header Transfer-Encoding"));
	}

	/** Each argument: the field {@code contentType}, the body of the node, and the body of the request. */
	static Stream<Arguments> formAndTextBodies() {
		return Stream.of(
				arguments("application/x-www-form-urlencoded", """
						{ "subject": "Router 7", "tags": [ "blue", 7 ], "city": "Zürich", "hours": 12.50 }""",
						"subject=Router+7&tags=blue&tags=7&city=Z%C3%BCrich&hours=12.50"),
				arguments("application/x-www-form-urlencoded", "{}", ""),
				arguments("text/plain", "\"Störung in Zürich\"", "Störung in Zürich"),
				arguments("text/csv; charset=UTF-8", "12.50", "12.50"));
	}

	/** A media type is unusual when it has an unknown charset or no subtype, or when it is very long. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("unusualMediaTypes")
	void sendGivesTheExternalSystemTheMediaTypeAsTypedAndTheBodyWhenTheMediaTypeIsUnusual(String description,
			String fields, String mediaType, String body) throws IOException {
		assertReceived(mediaType, body, receivedByAPlainServer(postTo("SYSTEM", fields), Optional.empty()));
	}

	/** The test proxy refuses a request body without a {@code Content-Length}. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("unusualMediaTypes")
	void sendGivesTheExternalSystemTheMediaTypeAsTypedAndTheBodyWhenAnUnusualMediaTypeGoesThroughAProxy(
			String description, String fields, String mediaType, String body) throws IOException {
		try (TestProxy proxy = new TestProxy()) {
			RequestProxy globalProxy = new RequestProxy(new ProxyAddress("127.0.0.1", proxy.port()), null, null,
					List.of());

			PlainRequest received = receivedByAPlainServer(postTo("SYSTEM", fields), Optional.of(globalProxy));

			assertEquals(1, proxy.requests().size(), "the number of requests to the proxy");
			assertReceived(mediaType, body, received);
		}
	}

	/** Each argument: a description, the fields of the node, and the media type and the body of the request. */
	static Stream<Arguments> unusualMediaTypes() {
		String longType = "application/json; profile=" + "a".repeat(1000);
		return Stream.of(
				arguments("JSON, a header with an unknown charset", """
						"request": { "header": { "Content-Type": "application/json; charset=unknown" }, "body": 42 }""",
						"application/json; charset=unknown", "42"),
				arguments("JSON, a contentType with an unknown charset", """
						"contentType": "application/json; charset=unknown", "request": { "body": 42 }""",
						"application/json; charset=unknown", "42"),
				arguments("JSON, a header without a subtype", """
						"request": { "header": { "Content-Type": "json" }, "body": 42 }""", "json", "42"),
				arguments("JSON, a contentType with more than 1000 characters", """
						"contentType": "%s", "request": { "body": 42 }""".formatted(longType), longType, "42"),
				arguments("a form, a contentType with an unknown charset", """
						"contentType": "application/x-www-form-urlencoded; charset=unknown",
						"request": { "body": { "city": "Zürich" } }""",
						"application/x-www-form-urlencoded; charset=unknown", "city=Z%C3%BCrich"),
				arguments("a text, a contentType with an unknown charset", """
						"contentType": "text/plain; charset=unknown", "request": { "body": "Zürich" }""",
						"text/plain; charset=unknown", "Zürich"));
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
						"request": { "header": { "Content-Type": "text/plain" }, "body": { "id": 1 } }""", "text/plain"),
				arguments("the field contentType, with a header that is null", """
						"contentType": "application/vnd.api+json",
						"request": { "header": { "Content-Type": null }, "body": { "id": 1 } }""",
						"application/vnd.api+json"));
	}

	/** Without a body, the format has no effect. An empty object has no parameter. */
	@ParameterizedTest(name = "node {index}")
	@ValueSource(strings = { "\"name\": \"Read the tickets\"", """
			"contentType": "text/plain", "request": { "path": {}, "query": {} }""", """
			"contentType": "application/xml; note=\\"€\\"", "request": { "query": { "state": "new" } }""" })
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

		NodeResult result = NodeFixture.send(action, prepared(action, node(ALIAS, aPost())), List.of(37, 2), null,
				FakeNodeSecrets.none());

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals("createTicket_1", failed.alias()),
				() -> assertEquals(List.of(37, 2), failed.round()),
				() -> assertEquals("/draft/nodes/createTicket_1", failed.path()),
				() -> assertNull(failed.step(), "the authentication step"),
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
		PreparedRequestNode prepared = prepared(action, node(ALIAS, aPost()));
		PreparedRequestNode with2Seconds = new PreparedRequestNode(prepared.alias(), prepared.path(), prepared.request(),
				prepared.filledRequest(), new RequestLimits(Duration.ofSeconds(2), true, ResponseFixture.MB), false);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class,
				NodeFixture.send(action, with2Seconds, List.of(), null, FakeNodeSecrets.none()));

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
		PreparedRequestNode prepared = prepared(action, node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "%1$s/%2$s",
				  "request": { "header": { "X-Api-Key": "%2$s" }, "body": { "password": "%2$s" } } }"""
			.formatted(systemUrl(), hidden)));

		NodeResult result = NodeFixture.send(action, prepared, List.of(), null, FakeNodeSecrets.none());

		String message = switch (result) {
			case NodeResult.Done _ -> "";
			case NodeResult.Divided _ -> throw new AssertionError("The node has no split.");
			case NodeResult.FailedRequest failed -> failed.message();
			case NodeResult.Stopped _ -> throw new AssertionError("Nothing stops the run.");
			case IncorrectNode incorrect -> incorrect.errors().toString();
		};
		assertAll(() -> assertEquals(1, externalSystem.findAll(anyRequestedFor(urlPathEqualTo("/" + hidden))).size()),
				() -> assertFalse(prepared.toString().contains(hidden), "a value in " + prepared),
				() -> assertFalse(result.toString().contains(hidden), "a value in " + result),
				() -> assertFalse(message.contains(hidden), "a value in " + message));
	}

	/** Each secret is only data, so its text can have the form of a placeholder or of a reference. */
	@ParameterizedTest(name = "[{index}] {0}")
	@MethodSource("headersWithASecret")
	void sendGivesTheExternalSystemTheSecretWhenAHeaderHasASecretGlobalVariable(String header, String secret,
			String expected) {
		NodeResult result = sendWithASecret(postOf("\"request\": { \"header\": { \"Authorization\": " + header + " } }"),
				new FakeRunValues().withSecret(TOKEN, secret).withValue("{#global.team}", "blue"));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of(expected), onlyRequest().header("Authorization").values());
	}

	/** Each argument: the JSON value of the header, the secret, and the received header. */
	static Stream<Arguments> headersWithASecret() {
		return Stream.of(arguments("\"{#global.token}\"", SECRET, SECRET),
				arguments("\"Bearer {#global.token}\"", SECRET, "Bearer " + SECRET),
				arguments("\"Key {#global.team}/{#global.token}; v=1\"", SECRET, "Key blue/" + SECRET + "; v=1"),
				arguments("{ \"$oc_expr\": \"concat('Bearer ', {#global.token})\" }", SECRET, "Bearer " + SECRET),
				arguments("{ \"$oc_expr\": \"concat('Basic ', base64(concat('user:', {#global.token})))\" }", "\u00E4",
						"Basic dXNlcjrDpA=="),
				arguments("\"Bearer {#global.token}\"", "{token} {#global.team}", "Bearer {token} {#global.team}"));
	}

	@Test
	void sendGivesTheExternalSystemEachValueInItsPlaceWhen2HeadersHaveASecret() {
		NodeInput node = withSecretVariable(node(ALIAS, """
				{ "type": "request", "method": "PUT", "url": "SYSTEM/tickets/{#global.team}/:ticketId",
				  "request": { "path": { "ticketId": "{#global.team}" }, "query": { "state": "{#global.team}" },
				               "header": { "Authorization": "Bearer {#global.token}", "X-Team": "{#global.team}",
				                           "X-Key": "{#global.key}" },
				               "body": { "subject": "Router {#global.team}" } } }""".replace("SYSTEM", systemUrl())), "key",
				systemUrl(), "https://tickets.example.com:443");
		FakeRunValues values = new FakeRunValues().withSecret(TOKEN, SECRET)
			.withSecret("{#global.key}", "Key-" + SECRET)
			.withValue("{#global.team}", "blue");

		assertInstanceOf(NodeResult.Done.class, sendWithASecret(node, values));

		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals("PUT", received.getMethod().getName()),
				() -> assertEquals("/tickets/blue/blue?state=blue", received.getUrl()),
				() -> assertEquals(List.of("Bearer " + SECRET), valuesOf("Authorization", received)),
				() -> assertEquals(List.of("Key-" + SECRET), valuesOf("X-Key", received)),
				() -> assertEquals(List.of("blue"), valuesOf("X-Team", received)),
				() -> assertEquals(List.of(JSON), valuesOf("Content-Type", received)),
				() -> assertEquals(JsonFixture.valueOf("{ \"subject\": \"Router blue\" }"),
						JsonFixture.valueOf(bodyOf(received))));
	}

	/** Between the 2 operations, the engine waits for a free place, and no plaintext waits with the node. */
	@Test
	void theNodeAsksForTheSecretOnlyAtTheSendWhenAHeaderHasASecretGlobalVariable() {
		FakeRunValues values = new FakeRunValues().withSecret(TOKEN, SECRET).withValue("{#global.system}", systemUrl());
		PreparedNode prepared = preparedOperation(action, withSecretVariable(node(ALIAS, """
				{ "type": "request", "method": "GET", "url": "{#global.system}/tickets",
				  "request": { "header": { "Authorization": "Bearer {#global.token}" } } }"""), "token", systemUrl()));

		FilledNode filled = assertInstanceOf(FilledNode.class, action.fill(prepared, List.of(37), values,
				noElementForm(), Optional.empty()));
		List<String> questionsOfTheFill = values.questions();
		NodeResult result = NodeFixture.send(action, filled, null, FakeNodeSecrets.none(), new RunStop());

		assertInstanceOf(NodeResult.Done.class, result);
		assertAll(() -> assertFalse(questionsOfTheFill.contains(TOKEN), "a question for the secret in the fill"),
				() -> assertTrue(values.questions().contains(TOKEN), "a question for the secret in the send"),
				() -> assertEquals(List.of("Bearer " + SECRET), valuesOf("Authorization", onlyRequest())));
	}

	/** The mark also replaces the header without a secret. */
	@ParameterizedTest(name = "status code {0}")
	@ValueSource(ints = { 201, 404 })
	void sendGivesTheMarkInPlaceOfTheHeadersInTheFilledRequestWhenAHeaderHasASecret(int statusCode) {
		answer(aResponse().withStatus(statusCode));

		NodeResult result = sendWithASecret(postOf("""
				"request": { "query": { "state": "new" },
				             "header": { "X-Team": "blue", "Authorization": "Bearer {#global.token}" },
				             "body": { "subject": "Router" } }"""), new FakeRunValues().withSecret(TOKEN, SECRET));

		FilledRequest filledRequest = switch (result) {
			case NodeResult.Done done -> done.filledRequest();
			case NodeResult.Divided _ -> throw new AssertionError("The node has no split.");
			case NodeResult.FailedRequest failed -> failed.filledRequest();
			case NodeResult.Stopped _ -> throw new AssertionError("Nothing stops the run.");
			case IncorrectNode incorrect -> throw new AssertionError("The node has errors: " + incorrect.errors());
		};
		assertEquals(Map.of("query", Map.of("state", "new"), "header", new FilledRequest.SecretPart(), "body",
				Map.of("subject", "Router")), filledRequest.parts());
	}

	/** The question mark permits the missing value, so the value of the header is {@code null}. */
	@Test
	void sendSendsTheRequestWithoutTheHeaderWhenThePathFindsNoPlaceInTheSecret() {
		NodeResult result = sendWithASecret(
				postOf("\"request\": { \"header\": { \"X-Key\": \"{#global.token.$.id?}\", \"X-Team\": \"blue\" } }"),
				new FakeRunValues().withMissing("{#global.token.$.id?}", MissingReason.NO_PLACE));

		assertInstanceOf(NodeResult.Done.class, result);
		LoggedRequest received = onlyRequest();
		assertAll(() -> assertFalse(received.containsHeader("X-Key"), "a header with the value null"),
				() -> assertEquals(List.of("blue"), valuesOf("X-Team", received)));
	}

	/** As JSON, the body would have quotes. */
	@Test
	void sendGivesTheExternalSystemATextBodyWhenTheSecretIsTheMediaTypeOfAText() {
		NodeResult result = sendWithASecret(postOf("""
				"request": { "header": { "Content-Type": "{#global.token}" }, "body": "Router 7" }"""),
				new FakeRunValues().withSecret(TOKEN, "text/plain"));

		assertInstanceOf(NodeResult.Done.class, result);
		LoggedRequest received = onlyRequest();
		assertAll(() -> assertEquals("Router 7", bodyOf(received)),
				() -> assertEquals(List.of("text/plain"), valuesOf("Content-Type", received)));
	}

	/** The part after the line break would be a header of its own. */
	@Test
	void sendGivesTheErrorOfTheHeaderAndTheExternalSystemGetsNoRequestWhenTheSecretHasALineBreak() {
		NodeResult result = sendWithASecret(postOf("""
				"request": { "header": { "Authorization": "Bearer {#global.token}" }, "body": { "id": 7 } }"""),
				new FakeRunValues().withSecret(TOKEN, SECRET + "\r\nX-Admin: 1"));

		assertEquals(List.of("/draft/nodes/createTicket_1/request/header/Authorization INCORRECT_VALUE"),
				placesOf(result));
		assertFalse(result.toString().contains(SECRET), "the secret in the result");
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/** Executes the node 1 time, outside a LOOP, in a run whose secret {@code token} has the address of the system. */
	private NodeResult sendWithASecret(String json, FakeRunValues values) {
		return sendWithASecret(node(ALIAS, json), values);
	}

	private NodeResult sendWithASecret(NodeInput node, FakeRunValues values) {
		return NodeFixture.send(action, preparedOperation(action, withSecretVariable(node, "token", systemUrl())),
				List.of(), values, null, FakeNodeSecrets.none());
	}

	/** Executes the node 1 time, outside a LOOP and without a proxy. */
	private NodeResult send(String json) {
		return NodeFixture.send(action, prepared(action, node(ALIAS, json)), List.of(), null, FakeNodeSecrets.none());
	}

	private NodeResult sendWithALimitOf1Mb() {
		return NodeFixture.send(action, prepared(action, node(ALIAS, aPost(), new PathLimits(1, 5, 1000))), List.of(),
				null, FakeNodeSecrets.none());
	}

	private static String aPost() {
		return postOf("\"request\": { \"body\": { \"subject\": \"Router\" } }");
	}

	/** @param fields the other fields of the node */
	private static String postOf(String fields) {
		return postTo(systemUrl(), fields);
	}

	/** @param fields the other fields of the node */
	private static String postTo(String system, String fields) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + system + "/tickets\", " + fields + " }";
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

	/**
	 * Executes the node 1 time with a plain server of the JDK as the external system, which answers 201. The assertion
	 * fails when the node is not done, and when the server got no request or more than 1.
	 *
	 * @param json  the node, with {@code SYSTEM} in place of the scheme, the host and the port of the server
	 * @param proxy the global proxy
	 * @return the request that the server got
	 */
	private PlainRequest receivedByAPlainServer(String json, Optional<RequestProxy> proxy) throws IOException {
		List<PlainRequest> requests = new CopyOnWriteArrayList<>();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			try (exchange) {
				requests.add(new PlainRequest(exchange.getRequestMethod(), exchange.getRequestHeaders(),
						new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
				exchange.sendResponseHeaders(201, -1);
			}
		});
		server.start();
		try {
			String url = "http://127.0.0.1:" + server.getAddress().getPort();
			NodeResult result = NodeFixture.send(action, prepared(action, node(ALIAS, json.replace("SYSTEM", url))),
					List.of(), null, FakeNodeSecrets.withProxy(() -> proxy));

			assertInstanceOf(NodeResult.Done.class, result);
			assertEquals(1, requests.size(), "the number of requests to the external system");
			return requests.getFirst();
		}
		finally {
			server.stop(0);
		}
	}

	private static void assertReceived(String mediaType, String body, PlainRequest received) {
		String length = String.valueOf(body.getBytes(StandardCharsets.UTF_8).length);
		assertAll(() -> assertEquals(body, received.body()),
				() -> assertEquals(List.of(mediaType), received.headers().get("Content-Type")),
				() -> assertEquals(List.of(length), received.headers().get("Content-Length")),
				() -> assertNull(received.headers().get("Transfer-Encoding"), "the header Transfer-Encoding"));
	}

	/**
	 * A request as the plain server reads it.
	 *
	 * @param method  the method as it came, in upper case or in lower case
	 * @param headers the values of each header; a look-up of a name is not case-sensitive
	 * @param body    the body, decoded from UTF-8
	 */
	private record PlainRequest(String method, Headers headers, String body) {

	}

	/** A port of the loopback address on which no server listens: a free port, closed again at once. */
	private static int aClosedPort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
			return socket.getLocalPort();
		}
	}

}
