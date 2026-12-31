package io.opencelium.execution.request;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.TestProxy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;

/**
 * The request client gives the full response of the last request of a node: the status code, each header and the body,
 * for each status code. The outcome of a response that does not come in full has no {@code response}. A status code
 * outside {@code 2XX} gives {@code STATUS_CODE} before {@code TIMEOUT} and {@code TOO_LARGE}, as for a connector test.
 * An answer of the proxy is no response. Nobody can tell who wrote a status code outside {@code 2XX} to an {@code http}
 * request through a proxy, and a page of the proxy can repeat the proxy credentials. So with a proxy username, the
 * outcome of such a response has none either.
 * <p>
 * The external system is a WireMock server on the loopback address with free ports. Its TLS certificate is self-signed.
 */
class FullResponseTest {

	private static final long SIZE_LIMIT = 1024;

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final RequestLimits LIMITS = new RequestLimits(Duration.ofSeconds(10), true, SIZE_LIMIT);

	private static final TooManyRequests FOR_3_SECONDS = new TooManyRequests(
			new RetryAfter.Delay(Duration.ofSeconds(3)));

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final RequestClient client = new RequestClient(EVALUATION_THREADS);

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
	void forgetTheAnswersAndTheRequests() {
		externalSystem.resetAll();
	}

	@Test
	void sendForFullResponseGivesTheStatusCodeEachHeaderAndTheBodyWhenTheStatusCodeIs2xx() {
		answer(aResponse().withStatus(201)
			.withHeader("Location", "/tickets/4711")
			.withHeader("Set-Cookie", "a=1; Path=/", "b=2")
			.withBody("{ \"id\": 4711 }"));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertAll(() -> assertNull(outcome.reason(), "the reason"), () -> assertEquals(201, outcome.statusCode()),
				() -> assertEquals(201, outcome.response().statusCode()),
				() -> assertEquals(List.of("/tickets/4711"), outcome.response().headers().get("Location")),
				() -> assertEquals(List.of("a=1; Path=/", "b=2"), outcome.response().headers().get("Set-Cookie")),
				() -> assertEquals("{ \"id\": 4711 }", outcome.response().body()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 302, 401, 404, 500 })
	void sendForFullResponseGivesStatusCodeAndTheResponseWhenTheStatusCodeIsOutside2xx(int statusCode) {
		answer(aResponse().withStatus(statusCode)
			.withHeader("X-Request-Id", "r-17")
			.withBody("{ \"error\": \"no such queue\" }"));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertAll(() -> assertEquals(RequestOutcome.Reason.STATUS_CODE, outcome.reason()),
				() -> assertEquals(statusCode, outcome.statusCode()),
				() -> assertEquals(statusCode, outcome.response().statusCode()),
				() -> assertEquals(List.of("r-17"), outcome.response().headers().get("X-Request-Id")),
				() -> assertEquals("{ \"error\": \"no such queue\" }", outcome.response().body()));
	}

	@Test
	void sendForFullResponseGivesAnEmptyBodyWhenTheStatusCodeIs204() {
		answer(aResponse().withStatus(204));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertAll(() -> assertNull(outcome.reason(), "the reason"),
				() -> assertEquals(204, outcome.response().statusCode()),
				() -> assertEquals("", outcome.response().body()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("charsets")
	void sendForFullResponseDecodesTheBodyWithTheCharsetOfItsMediaTypeAndElseWithUtf8(String contentType,
			Charset charset) {
		answer(aResponse().withStatus(200)
			.withHeader("Content-Type", contentType)
			.withBody("Störung in Zürich".getBytes(charset)));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertEquals("Störung in Zürich", outcome.response().body());
	}

	static Stream<Arguments> charsets() {
		return Stream.of(Arguments.of("text/plain; charset=ISO-8859-1", StandardCharsets.ISO_8859_1),
				Arguments.of("application/json", StandardCharsets.UTF_8));
	}

	@Test
	void sendForFullResponseGivesTheFullBodyWhenTheBodyHasExactlyTheSizeLimit() {
		answer(aResponse().withStatus(200).withBody("x".repeat(1024)));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertEquals("x".repeat(1024), outcome.response().body());
	}

	@Test
	void sendForFullResponseGivesTooLargeAndNoResponseWhenTheBodyIsLargerThanTheSizeLimit() {
		answer(aResponse().withStatus(200).withBody("x".repeat(1025)));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertEquals(new FullOutcome(RequestOutcome.Reason.TOO_LARGE, 200, null), outcome);
	}

	@Test
	void sendForFullResponseGivesStatusCodeAndNoResponseWhenTheBodyOfA404IsLargerThanTheSizeLimit() {
		answer(aResponse().withStatus(404).withBody("x".repeat(1025)));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertEquals(new FullOutcome(RequestOutcome.Reason.STATUS_CODE, 404, null), outcome);
	}

	@Test
	void sendForFullResponseGivesTimeoutAndNoResponseWhenTheBodyOfA200DoesNotComeInTheTimeLimit() {
		assertEquals(new FullOutcome(RequestOutcome.Reason.TIMEOUT, 200, null), outcomeOfASlowBody(200));
	}

	@Test
	void sendForFullResponseGivesStatusCodeAndNoResponseWhenTheBodyOfA404DoesNotComeInTheTimeLimit() {
		assertEquals(new FullOutcome(RequestOutcome.Reason.STATUS_CODE, 404, null), outcomeOfASlowBody(404));
	}

	/** The server closes the connection after the first of 100 bytes. The fault of WireMock always has a 200. */
	@Test
	void sendForFullResponseGivesStatusCodeAndNoResponseWhenTheConnectionBreaksInTheBodyOfA404() throws IOException {
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
				ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			threads.submit(() -> answer404WithTheFirstByteOnly(server));
			PreparedRequest request = new PreparedRequest("GET",
					URI.create("http://127.0.0.1:" + server.getLocalPort() + "/tickets"), Map.of(), null);

			FullOutcome outcome = client.sendForFullResponse(request, LIMITS, Optional.empty());

			assertEquals(new FullOutcome(RequestOutcome.Reason.STATUS_CODE, 404, null), outcome);
		}
	}

	/** The top-level domain {@code invalid} is reserved, so no DNS server knows the host. */
	@Test
	void sendForFullResponseGivesNoConnectionAndNoResponseWhenTheHostIsUnknown() {
		PreparedRequest request = new PreparedRequest("GET", URI.create("http://tickets.invalid/"), Map.of(), null);

		FullOutcome outcome = client.sendForFullResponse(request, LIMITS, Optional.empty());

		assertEquals(new FullOutcome(RequestOutcome.Reason.NO_CONNECTION, null, null), outcome);
	}

	@Test
	void sendForFullResponseGivesTheResponseAndZeroesTheProxyPasswordWhenTheRequestGoesThroughAProxy() {
		answer(aResponse().withStatus(200).withBody("the ticket"));
		String password = "Proxy-" + UUID.randomUUID();
		byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);

		try (TestProxy proxy = new TestProxy()) {
			proxy.requireCredentials("oc-proxy", password);
			FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS,
					Optional.of(new RequestProxy(addressOf(proxy), "oc-proxy", passwordBytes, List.of())));

			assertEquals("the ticket", outcome.response().body());
			assertEquals(1, proxy.requests().size(), "the requests to the proxy");
		}
		assertArrayEquals(new byte[passwordBytes.length], passwordBytes, "the bytes of the proxy password");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 302, 403, 404, 502 })
	void sendForFullResponseGivesStatusCodeAndNoResponseWhenAnHttpRequestWithProxyCredentialsGetsAStatusCodeOutside2xx(
			int statusCode) {
		answer(aResponse().withStatus(statusCode).withBody("The request had these headers:"));

		try (TestProxy proxy = new TestProxy()) {
			FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS,
					Optional.of(withProxyCredentials(proxy, List.of())));

			assertEquals(new FullOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode, null), outcome);
			assertEquals(1, proxy.requests().size(), "the requests to the proxy");
		}
	}

	/** Without a proxy username, the request has no proxy credentials that a page of the proxy can repeat. */
	@Test
	void sendForFullResponseGivesTheResponseOfA404WhenTheProxyHasNoProxyUsername() {
		answer(aResponse().withStatus(404).withBody("no such ticket"));

		try (TestProxy proxy = new TestProxy()) {
			FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS,
					Optional.of(new RequestProxy(addressOf(proxy), null, null, List.of())));

			assertEquals("no such ticket", outcome.response().body());
			assertEquals(1, proxy.requests().size(), "the requests to the proxy");
		}
	}

	/** The request in the tunnel has no proxy credentials: the proxy got them before, with the request for the tunnel. */
	@Test
	void sendForFullResponseGivesTheResponseOfA404WhenAnHttpsRequestGoesThroughATunnelWithProxyCredentials() {
		answer(aResponse().withStatus(404).withBody("no such ticket"));
		RequestLimits withoutTheCertificateCheck = new RequestLimits(Duration.ofSeconds(10), false, SIZE_LIMIT);

		try (TestProxy proxy = new TestProxy()) {
			FullOutcome outcome = client.sendForFullResponse(
					aGetOf("https://127.0.0.1:" + externalSystem.httpsPort() + "/tickets"), withoutTheCertificateCheck,
					Optional.of(withProxyCredentials(proxy, List.of())));

			assertEquals("no such ticket", outcome.response().body());
			assertEquals(1, proxy.requests().size(), "the requests to the proxy");
		}
	}

	@Test
	void sendForFullResponseGivesTheResponseOfA404WhenTheHostIsANoProxyHost() {
		answer(aResponse().withStatus(404).withBody("no such ticket"));

		try (TestProxy proxy = new TestProxy()) {
			FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS,
					Optional.of(withProxyCredentials(proxy, List.of("127.0.0.1"))));

			assertEquals("no such ticket", outcome.response().body());
			assertEquals(List.of(), proxy.requests(), "the requests to the proxy");
		}
	}

	@Test
	void sendForFullResponseGivesProxyAndNoResponseWhenTheProxyAnswers407() {
		answer(aResponse().withStatus(200));

		try (TestProxy proxy = new TestProxy()) {
			proxy.requireCredentials("oc-proxy", "Proxy-" + UUID.randomUUID());
			FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS,
					Optional.of(new RequestProxy(addressOf(proxy), null, null, List.of())));

			assertEquals(new FullOutcome(RequestOutcome.Reason.PROXY, null, null), outcome);
		}
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/** A log line can show the outcome. */
	@Test
	void sendForFullResponseGivesAnOutcomeWhoseTextShowsNoHeaderAndNoBody() {
		String token = "Token-" + UUID.randomUUID();
		answer(aResponse().withStatus(200).withHeader("X-Session", token).withBody("{ \"token\": \"" + token + "\" }"));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertEquals(List.of(token), outcome.response().headers().get("X-Session"));
		assertFalse(outcome.toString().contains(token), "a value in " + outcome);
	}

	/** The name of a header has no upper and lower case in HTTP. */
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			Retry-After | 3                             | 3
			retry-after | Wed, 02 Jan 2030 02:00:10 GMT | 10
			""")
	void sendForFullResponseGivesTheTimeOfRetryAfterWhenTheResponseHasTheHeader(String name, String header,
			long seconds) {
		answer(aResponse().withStatus(429).withHeader(name, header).withBody("too many requests"));

		FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS, Optional.empty());

		assertAll(() -> assertEquals(429, outcome.statusCode()),
				() -> assertEquals("too many requests", outcome.response().body()),
				() -> assertRetryAfter(Duration.ofSeconds(seconds), outcome));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("responsesWithoutAFullBody")
	void sendForFullResponseGivesTheTimeOfRetryAfterWhenTheBodyDoesNotComeInFull(String description,
			ResponseDefinitionBuilder response, RequestOutcome.Reason reason) {
		answer(response.withHeader("Retry-After", "3"));

		FullOutcome outcome = client.sendForFullResponse(aGet(),
				new RequestLimits(Duration.ofSeconds(2), true, SIZE_LIMIT), Optional.empty());

		assertAll(() -> assertEquals(reason, outcome.reason()),
				() -> assertNull(outcome.response(), "the response"),
				() -> assertRetryAfter(Duration.ofSeconds(3), outcome));
	}

	static Stream<Arguments> responsesWithoutAFullBody() {
		return Stream.of(
				Arguments.of("503, larger than the size limit", aResponse().withStatus(503).withBody("x".repeat(1025)),
						RequestOutcome.Reason.STATUS_CODE),
				Arguments.of("503, slower than the time limit", aSlowBody(503), RequestOutcome.Reason.STATUS_CODE),
				Arguments.of("200, slower than the time limit", aSlowBody(200), RequestOutcome.Reason.TIMEOUT));
	}

	private static ResponseDefinitionBuilder aSlowBody(int statusCode) {
		return aResponse().withStatus(statusCode).withBody("x".repeat(100)).withChunkedDribbleDelay(100, 10_000);
	}

	@Test
	void sendForFullResponseGivesATimeOfRetryAfterOnlyWhenTheHeaderIsCorrect() {
		assertAll(() -> assertNull(outcomeOf(aResponse().withStatus(429)).retryAfter(), "without the header"),
				() -> assertNull(outcomeOf(aResponse().withStatus(429).withHeader("Retry-After", "soon")).retryAfter(),
						"a text"),
				() -> assertNull(outcomeOf(aResponse().withStatus(429).withHeader("Retry-After", "-1")).retryAfter(),
						"a negative number"),
				() -> assertRetryAfter(Duration.ZERO,
						outcomeOf(aResponse().withStatus(429).withHeader("Retry-After", "0"))));
	}

	/** A log line can show the outcome. */
	@Test
	void sendForFullResponseGivesAnOutcomeWhoseTextShowsNoTimeOfRetryAfter() {
		FullOutcome outcome = outcomeOf(aResponse().withStatus(429).withHeader("Retry-After", "735192648301"));

		assertNotNull(outcome.retryAfter(), "the time of the header");
		assertFalse(outcome.toString().contains("735192648301"), "the seconds in " + outcome);
		assertFalse(outcome.toString().contains("204220180"), "the hours in " + outcome);
	}

	@ParameterizedTest
	@ValueSource(ints = { 429, 400, 403, 404, 500, 503, 599 })
	void sendForFullResponseGivesARefusalWithTheTimeOfRetryAfterWhenTheStatusCodeIsAnError(int statusCode) {
		FullOutcome outcome = outcomeOf(aResponse().withStatus(statusCode).withHeader("Retry-After", "3"));

		assertEquals(FOR_3_SECONDS, outcome.refusal());
	}

	/** Usually, a {@code 403} alone tells that a permission is missing. */
	@Test
	void sendForFullResponseGivesARefusalOnlyWhenTheStatusCodeIs429OrAnErrorHasACorrectRetryAfter() {
		assertAll(
				() -> assertEquals(new TooManyRequests(null), outcomeOf(aResponse().withStatus(429)).refusal(),
						"429 alone"),
				() -> assertEquals(new TooManyRequests(null),
						outcomeOf(aResponse().withStatus(429).withHeader("Retry-After", "soon")).refusal(),
						"429 with a text"),
				() -> assertNotNull(outcomeOf(aResponse().withStatus(403).withHeader("Retry-After", "0")).refusal(),
						"403 with 0 seconds"),
				() -> assertNull(outcomeOf(aResponse().withStatus(403)).refusal(), "403 alone"),
				() -> assertNull(outcomeOf(aResponse().withStatus(403).withHeader("Retry-After", "soon")).refusal(),
						"403 with a text"),
				() -> assertNull(outcomeOf(aResponse().withStatus(302).withHeader("Retry-After", "3")).refusal(),
						"a redirect"),
				() -> assertNull(outcomeOf(aResponse().withStatus(200).withHeader("Retry-After", "3")).refusal(),
						"a success"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("errorsWithoutAFullBody")
	void sendForFullResponseGivesARefusalWhenTheBodyOfTheErrorDoesNotComeInFull(String description,
			ResponseDefinitionBuilder response) {
		answer(response.withHeader("Retry-After", "3"));

		FullOutcome outcome = client.sendForFullResponse(aGet(),
				new RequestLimits(Duration.ofSeconds(2), true, SIZE_LIMIT), Optional.empty());

		assertNull(outcome.response(), "the response");
		assertEquals(FOR_3_SECONDS, outcome.refusal());
	}

	static Stream<Arguments> errorsWithoutAFullBody() {
		return Stream.of(
				Arguments.of("larger than the size limit", aResponse().withStatus(403).withBody("x".repeat(1025))),
				Arguments.of("slower than the time limit", aSlowBody(429)));
	}

	/** The outcome has no response then, so nobody else can make this decision. */
	@Test
	void sendForFullResponseGivesARefusalWhenAnHttpRequestWithProxyCredentialsGets403WithRetryAfter() {
		answer(aResponse().withStatus(403).withHeader("Retry-After", "3"));

		try (TestProxy proxy = new TestProxy()) {
			FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS,
					Optional.of(withProxyCredentials(proxy, List.of())));

			assertNull(outcome.response(), "the response");
			assertEquals(FOR_3_SECONDS, outcome.refusal());
		}
	}

	/** A log line can show the outcome. */
	@Test
	void sendForFullResponseGivesARefusalWhoseTextShowsNoTimeWhenTheResponseHasRetryAfter() {
		FullOutcome outcome = outcomeOf(aResponse().withStatus(429).withHeader("Retry-After", "735192"));

		assertNotNull(outcome.refusal(), "the refusal");
		for (String text : List.of(outcome.toString(), outcome.refusal().toString())) {
			assertFalse(text.contains("735192"), "the seconds in " + text);
			assertFalse(text.contains("204H"), "the hours in " + text);
		}
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			200 | { "state": "THROTTLED" }         | true
			200 | { "state": "throttled" }         | false
			200 | { "state": "rateLimitExceeded" } | false
			201 | { "state": "THROTTLED" }         | false
			403 | { "state": "rateLimitExceeded" } | true
			403 | { "state": "quota" }             | true
			403 | { "state": "no permission" }     | false
			429 | { "state": "slow down" }         | true
			500 | { "state": "rateLimitExceeded" } | false
			503 | { "state": "in maintenance" }    | true
			""")
	void sendForFullResponseGivesARefusalOnlyWhenTheStatusCodeIs429OrARefusalRuleApplies(int statusCode, String body,
			boolean refused) {
		FullOutcome outcome = outcomeWith(aResponse().withStatus(statusCode).withBody(body),
				new RefusalRule("403", "rateLimitExceeded"), new RefusalRule("403", "quota"),
				new RefusalRule("503", null), new RefusalRule("200", "THROTTLED"));

		assertEquals(refused ? new TooManyRequests(null) : null, outcome.refusal());
		assertEquals(statusCode, outcome.statusCode());
	}

	@Test
	void sendForFullResponseGivesTheFullResponseWhenARefusalRuleDoesNotFindItsTextInA200() {
		FullOutcome outcome = outcomeWith(aResponse().withStatus(200).withBody("{ \"id\": 4711 }"),
				new RefusalRule("200", "THROTTLED"));

		assertNull(outcome.reason(), "the reason");
		assertNull(outcome.refusal(), "the refusal");
		assertEquals("{ \"id\": 4711 }", outcome.response().body());
	}

	@ParameterizedTest
	@ValueSource(ints = { 200, 403 })
	void sendForFullResponseGivesARefusalWithTheTimeOfRetryAfterWhenARefusalRuleApplies(int statusCode) {
		FullOutcome outcome = outcomeWith(
				aResponse().withStatus(statusCode).withHeader("Retry-After", "3").withBody("THROTTLED"),
				new RefusalRule("200", "THROTTLED"), new RefusalRule("403", "THROTTLED"));

		assertEquals(FOR_3_SECONDS, outcome.refusal());
	}

	@Test
	void sendForFullResponseGivesARefusalWithTheTimeOfRetryAfterWhenAnErrorHasItAndNoRefusalRuleApplies() {
		FullOutcome outcome = outcomeWith(aResponse().withStatus(500).withHeader("Retry-After", "3").withBody("busy"),
				new RefusalRule("500", "THROTTLED"), new RefusalRule("503", null));

		assertEquals(FOR_3_SECONDS, outcome.refusal());
	}

	@Test
	void sendForFullResponseGivesARefusalWhenTheRuleHasNoTextAndTheBodyDoesNotComeInFull() {
		FullOutcome outcome = outcomeWith(aResponse().withStatus(503).withBody("x".repeat(1025)),
				new RefusalRule("503", null));

		assertNull(outcome.response(), "the response");
		assertEquals(new TooManyRequests(null), outcome.refusal());
	}

	/** The page of a proxy can repeat the proxy password, and a refusal by a text tells that the page has this text. */
	@ParameterizedTest(name = "the text of the rule: {0}")
	@CsvSource({ "rateLimitExceeded, false", ", true" })
	void sendForFullResponseGivesARefusalOnlyByARuleWithoutATextWhenAnErrorComesThroughAProxyWithCredentials(
			String text, boolean refused) {
		answer(aResponse().withStatus(403).withBody("rateLimitExceeded"));

		try (TestProxy proxy = new TestProxy()) {
			FullOutcome outcome = client.sendForFullResponse(aGet(), LIMITS,
					Optional.of(withProxyCredentials(proxy, List.of())), List.of(new RefusalRule("403", text)));

			assertNull(outcome.response(), "the response");
			assertEquals(refused ? new TooManyRequests(null) : null, outcome.refusal());
		}
	}

	/** A log line can show the outcome. */
	@Test
	void sendForFullResponseGivesAnOutcomeWhoseTextDoesNotShowTheTextOfTheRefusalRuleWhenTheRuleApplies() {
		String text = "Text-" + UUID.randomUUID();

		FullOutcome outcome = outcomeWith(aResponse().withStatus(200).withBody(text), new RefusalRule("200", text));

		assertNotNull(outcome.refusal(), "the refusal");
		assertFalse(outcome.toString().contains(text), "the text of the rule in " + outcome);
	}

	private FullOutcome outcomeWith(ResponseDefinitionBuilder response, RefusalRule... rules) {
		answer(response);
		return client.sendForFullResponse(aGet(), LIMITS, Optional.empty(), List.of(rules));
	}

	private FullOutcome outcomeOf(ResponseDefinitionBuilder response) {
		answer(response);
		return client.sendForFullResponse(aGet(), LIMITS, Optional.empty());
	}

	private static void assertRetryAfter(Duration expected, FullOutcome outcome) {
		assertNotNull(outcome.retryAfter(), "the time of the header Retry-After");
		assertEquals(expected, outcome.retryAfter().waitFrom(NOW));
	}

	/**
	 * The status and the headers come after 100 ms, and the full body only after 10 seconds. The send must end at the
	 * time limit of 2 seconds.
	 */
	private FullOutcome outcomeOfASlowBody(int statusCode) {
		answer(aSlowBody(statusCode));
		RequestLimits with2Seconds = new RequestLimits(Duration.ofSeconds(2), true, SIZE_LIMIT);

		return assertTimeout(Duration.ofSeconds(5),
				() -> client.sendForFullResponse(aGet(), with2Seconds, Optional.empty()));
	}

	private static void answer(ResponseDefinitionBuilder response) {
		externalSystem.stubFor(any(anyUrl()).willReturn(response));
	}

	/** Reads the request to the end of its headers, sends the status, the headers and 1 byte, and closes the socket. */
	private static Void answer404WithTheFirstByteOnly(ServerSocket server) throws IOException {
		try (Socket socket = server.accept()) {
			BufferedReader request = new BufferedReader(
					new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
			String line = request.readLine();
			while (line != null && !line.isEmpty()) {
				line = request.readLine();
			}
			socket.getOutputStream()
				.write("HTTP/1.1 404 Not Found\r\nContent-Length: 100\r\n\r\na".getBytes(StandardCharsets.US_ASCII));
		}
		return null;
	}

	private static PreparedRequest aGet() {
		return aGetOf("http://127.0.0.1:" + externalSystem.port() + "/tickets");
	}

	private static PreparedRequest aGetOf(String url) {
		return new PreparedRequest("GET", URI.create(url), Map.of(), null);
	}

	/** The test proxy with a proxy username and a new random proxy password. */
	private static RequestProxy withProxyCredentials(TestProxy proxy, List<String> noProxyHosts) {
		return new RequestProxy(addressOf(proxy), "oc-proxy",
				("Proxy-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8), noProxyHosts);
	}

	private static ProxyAddress addressOf(TestProxy proxy) {
		return new ProxyAddress("127.0.0.1", proxy.port());
	}

}
