package io.opencelium.execution.request;

import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.Notifier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fixture.ShortSends;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The request client sends 1 prepared request with its method, its URL, its headers and its body, and gives the
 * outcome: a response with a {@code 2XX} status code has no reason, and each other status code gives the reason
 * {@code STATUS_CODE}, with the status code in both cases. The client follows no redirect, so a redirect gives its own
 * status code, and the external system gets no request for its target.
 * <p>
 * With the responses of the operation, a {@code 2XX} response whose body comes in full and is not larger than the size
 * limit gives the reason {@code ERROR_CONDITION} with the status code when an error condition applies. The client reads
 * the body as text with the charset of the header {@code Content-Type}, else with UTF-8. A body that does not come in
 * full in the time limit gives {@code TIMEOUT} first, and a body larger than the size limit gives {@code TOO_LARGE}
 * first.
 * <p>
 * With value paths, for example the paths of the step references of an authentication step, a {@code 2XX} response
 * with a complete body and no error condition that applies gives the text that each value path finds, also through a
 * proxy. A number, {@code true} and {@code false} give their JSON text, a path {@code header.$} reads a header, and
 * {@code header.$.cookies} gives the name=value part of each header {@code Set-Cookie}. A value path that finds no
 * text, number, {@code true} or {@code false} gives the reason {@code NO_VALUE} with the status code. A failed request
 * gives no value, the time limit of the request also bounds the value paths, and the text of the outcome shows no
 * value. An optional path gives its text when it finds one, and when it finds none it gives no reason, no text, and the
 * other texts stay.
 * <p>
 * The external system is a WireMock server on the loopback address with a free port, which records each request.
 */
class RequestClientTest {

	private static final RequestLimits LIMITS = new RequestLimits(Duration.ofSeconds(10), true, 10L * 1024 * 1024);

	/**
	 * For an evaluation that never ends, so a test takes the full time. The response must come in this time also on a
	 * busy computer, else the outcome has no status code.
	 */
	private static final RequestLimits EVALUATION_TIME_LIMIT = new RequestLimits(Duration.ofSeconds(3), true,
			LIMITS.maxResponseBodyBytes());

	private static final String STATUS_PATH = "/status";

	private static final String TARGET_PATH = "/elsewhere";

	/** The response {@code 200} of the operation, which is an error when its body has the field {@code error}. */
	private static final List<Response> ERROR_EXISTS = List
		.of(new Response("200", null, null, List.of(new ErrorCondition("body.$.error", true, null, null))));

	private static WireMockServer externalSystem;

	/** The default threads of the evaluations of the error conditions, as the application makes them. */
	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final RequestClient client = new RequestClient(EVALUATION_THREADS);

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().notifier(new Silent()));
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

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 200, 201, 204 })
	void sendGivesNoReasonAndTheStatusCodeWhenTheResponseHasA2xxStatusCode(int statusCode) {
		answer(statusCode);

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS);

		assertEquals(new RequestOutcome(null, statusCode), outcome);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 401, 403 })
	void sendGivesTheReasonStatusCodeWithTheStatusCodeWhenTheResponseIs401Or403(int statusCode) {
		answer(statusCode);

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode), outcome);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 400, 404, 500, 503 })
	void sendGivesTheReasonStatusCodeWithTheStatusCodeWhenTheResponseHasAnotherErrorStatusCode(int statusCode) {
		answer(statusCode);

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode), outcome);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 301, 302, 303, 307, 308 })
	void sendGivesTheReasonStatusCodeAndSendsNoRequestToTheTargetWhenTheResponseIsARedirect(int statusCode) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(statusCode).withHeader("Location", urlOf(TARGET_PATH).toString())));
		externalSystem.stubFor(any(urlPathEqualTo(TARGET_PATH)).willReturn(aResponse().withStatus(200)));

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode), outcome);
		externalSystem.verify(1, anyRequestedFor(urlPathEqualTo(STATUS_PATH)));
		externalSystem.verify(0, anyRequestedFor(urlPathEqualTo(TARGET_PATH)));
	}

	@Test
	void sendGivesTheMethodThePathTheQueryTheHeadersAndTheJsonBodyToTheExternalSystem() {
		answer(201);
		String apiKey = "Key-" + UUID.randomUUID();
		String body = "{\"subject\": \"blue status\", \"priority\": 3}";
		PreparedRequest request = new PreparedRequest("POST", urlOf("/teams/7/status?state=open&limit=50"),
				Map.of("X-Api-Key", apiKey, "X-Team", "Team blue", "Content-Type", "application/json"), body);

		ShortSends.send(client, request, LIMITS);

		externalSystem.verify(1, anyRequestedFor(urlPathEqualTo("/teams/7/status")));
		externalSystem.verify(1, postRequestedFor(urlPathEqualTo("/teams/7/status"))
			.withQueryParam("state", equalTo("open"))
			.withQueryParam("limit", equalTo("50"))
			.withHeader("X-Api-Key", equalTo(apiKey))
			.withHeader("X-Team", equalTo("Team blue"))
			.withHeader("Content-Type", containing("application/json"))
			.withRequestBody(equalToJson(body)));
	}

	@Test
	void sendGivesTheMethodThePathAndTheHeadersToTheExternalSystemWhenTheRequestHasNoBody() {
		answer(200);
		String apiKey = "Key-" + UUID.randomUUID();
		PreparedRequest request = new PreparedRequest("GET", urlOf(STATUS_PATH), Map.of("X-Api-Key", apiKey), null);

		ShortSends.send(client, request, LIMITS);

		externalSystem.verify(1, anyRequestedFor(urlPathEqualTo(STATUS_PATH)));
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH)).withHeader("X-Api-Key", equalTo(apiKey)));
	}

	/**
	 * A line break in a header name would end the header and start another one, for example a second header
	 * {@code Host}. The client sends no byte of such a request.
	 */
	@Test
	void sendThrowsIllegalStateExceptionAndSendsNoRequestWhenAHeaderNameHasALineBreak() {
		answer(200);
		PreparedRequest request = new PreparedRequest("GET", urlOf(STATUS_PATH),
				Map.of("X-Team\r\nHost: other.example.net", "7"), null);

		assertThrows(IllegalStateException.class, () -> ShortSends.send(client, request, LIMITS));

		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/**
	 * A line break in a method would end the first line of the request and start a header. {@code CONNECT} opens a tunnel
	 * through a proxy, and an answer to {@code TRACE} can repeat the credentials of the proxy.
	 */
	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "", "GET /", "GET / HTTP/1.1\r\nX-Admin: 1", "CONNECT", "connect", "TRACE", "Trace" })
	void sendThrowsIllegalStateExceptionAndSendsNoRequestWhenTheMethodIsNotPermitted(String method) {
		answer(200);
		PreparedRequest request = new PreparedRequest(method, urlOf(STATUS_PATH), Map.of(), null);

		assertThrows(IllegalStateException.class, () -> ShortSends.send(client, request, LIMITS));

		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/** A line break in a header value would end the header and start another one. */
	@Test
	void sendThrowsIllegalStateExceptionAndSendsNoRequestWhenAHeaderValueHasALineBreak() {
		answer(200);
		PreparedRequest request = new PreparedRequest("GET", urlOf(STATUS_PATH),
				Map.of("X-Team", "7\r\nX-Admin: true"), null);

		assertThrows(IllegalStateException.class, () -> ShortSends.send(client, request, LIMITS));

		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/**
	 * The timer closes the HTTP client of a request at its time limit. A request that ends before its time limit
	 * removes that close from the queue of the timer, so that the timer holds no HTTP client after its request.
	 */
	@Test
	void sendLeavesNoCloseInTheQueueOfTheTimerWhenTheRequestEndsBeforeItsTimeLimit() {
		answer(200);
		ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1);
		timer.setRemoveOnCancelPolicy(true);
		try (RequestClient timedClient = new RequestClient(EVALUATION_THREADS, timer)) {
			RequestOutcome outcome = ShortSends.send(timedClient, get(STATUS_PATH), LIMITS);

			assertEquals(new RequestOutcome(null, 200), outcome);
			assertTrue(timer.getQueue().isEmpty(), "the queue of the timer after the request");
		}
	}

	/** A {@code 503} with the header {@code Retry-After} is no reason for a second request: the client retries nothing. */
	@Test
	void sendGivesTheReasonStatusCodeAndSendsTheRequestOnceWhenTheResponseIs503WithRetryAfter() {
		externalSystem.stubFor(
				any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(503).withHeader("Retry-After", "1")));

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS);

		assertEquals(RequestOutcome.Reason.STATUS_CODE, outcome.reason());
		assertEquals(503, outcome.statusCode());
		assertEquals(Map.of(), outcome.values());
		externalSystem.verify(1, anyRequestedFor(urlPathEqualTo(STATUS_PATH)));
	}

	@ParameterizedTest
	@ValueSource(ints = { 429, 400, 403, 404, 500, 503, 599 })
	void sendGivesARefusalWithTheTimeOfRetryAfterWhenTheStatusCodeIsAnError(int statusCode) {
		assertEquals(new TooManyRequests(new RetryAfter.Delay(Duration.ofSeconds(3))),
				outcomeOf(statusCode, "3").refusal());
	}

	@ParameterizedTest(name = "Retry-After: {0}")
	@CsvSource(value = { "NONE", "soon", "-1" }, nullValues = "NONE")
	void sendGivesARefusalWithoutATimeWhenA429HasNoCorrectRetryAfter(@Nullable String retryAfter) {
		assertEquals(new TooManyRequests(null), outcomeOf(429, retryAfter).refusal());
	}

	/** Usually, a {@code 403} alone tells that a permission is missing. */
	@Test
	void sendGivesARefusalForAnotherStatusCodeThan429OnlyWhenItIsAnErrorWithACorrectRetryAfter() {
		assertAll(() -> assertNotNull(outcomeOf(403, "0").refusal(), "403 with 0 seconds"),
				() -> assertNotNull(outcomeOf(503, "Tue, 01 Jan 2030 02:00:00 GMT").refusal(), "503 with a date"),
				() -> assertNull(outcomeOf(403, null).refusal(), "403 alone"),
				() -> assertNull(outcomeOf(403, "soon").refusal(), "403 with a text"),
				() -> assertNull(outcomeOf(503, "-1").refusal(), "503 with a negative number"),
				() -> assertNull(outcomeOf(302, "3").refusal(), "a redirect"),
				() -> assertNull(outcomeOf(200, "3").refusal(), "a success"));
	}

	/** A log line can show the outcome. */
	@Test
	void sendGivesARefusalWhoseTextShowsNoTimeWhenTheResponseHasRetryAfter() {
		RequestOutcome outcome = outcomeOf(429, "735192");

		assertNotNull(outcome.refusal(), "the refusal");
		for (String text : List.of(outcome.toString(), outcome.refusal().toString())) {
			assertFalse(text.contains("735192"), "the seconds in " + text);
			assertFalse(text.contains("204H"), "the hours in " + text);
		}
	}

	private RequestOutcome outcomeOf(int statusCode, @Nullable String retryAfter) {
		ResponseDefinitionBuilder response = aResponse().withStatus(statusCode);
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(retryAfter == null ? response : response.withHeader("Retry-After", retryAfter)));
		return ShortSends.send(client, get(STATUS_PATH), LIMITS);
	}

	/** Without the rule, the second body gives the token, and the first one gives the reason {@code NO_VALUE}. */
	@ParameterizedTest
	@ValueSource(strings = { "{\"state\": \"THROTTLED\"}", "{\"state\": \"THROTTLED\", \"access_token\": \"T-1\"}" })
	void sendGivesErrorConditionAndARefusalAndNoValueWhenARefusalRuleFindsItsTextInA200(String body) {
		answerJson(200, body);
		InvokerPath token = InvokerPath.parse("body.$.access_token");

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS, List.of(), Optional.empty(), List.of(token),
				List.of(), List.of(new RefusalRule("200", "THROTTLED")));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.ERROR_CONDITION, 200, Map.of(),
				new TooManyRequests(null)), outcome);
	}

	@Test
	void sendGivesTheValueAndNoRefusalWhenARefusalRuleDoesNotFindItsTextInA200() {
		answerJson(200, "{\"access_token\": \"T-1\"}");
		InvokerPath token = InvokerPath.parse("body.$.access_token");

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS, List.of(), Optional.empty(), List.of(token),
				List.of(), List.of(new RefusalRule("200", "THROTTLED")));

		assertEquals(new RequestOutcome(null, 200, Map.of(token, "T-1")), outcome);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("responsesToTheRefusalRules")
	void sendGivesARefusalOnlyWhenTheStatusCodeIs429OrARefusalRuleApplies(int statusCode, String body,
			boolean refused) {
		answerText(statusCode, body);

		RequestOutcome outcome = sendWith(new RefusalRule("403", "rateLimitExceeded"), new RefusalRule("403", "quota"),
				new RefusalRule("503", null), new RefusalRule("200", "THROTTLED"));

		assertEquals(refused ? new TooManyRequests(null) : null, outcome.refusal());
		assertEquals(statusCode, outcome.statusCode());
	}

	static Stream<Arguments> responsesToTheRefusalRules() {
		return Stream.of(arguments(403, "reason: rateLimitExceeded, wait", true),
				arguments(403, "The quota is empty.", true), arguments(403, "No permission.", false),
				arguments(403, "", false), arguments(403, "THROTTLED", false), arguments(503, "", true),
				arguments(503, "In maintenance.", true), arguments(500, "rateLimitExceeded", false),
				arguments(200, "THROTTLED", true), arguments(200, "throttled", false),
				arguments(200, "rateLimitExceeded", false), arguments(201, "THROTTLED", false),
				arguments(429, "Slow down.", true));
	}

	@ParameterizedTest
	@ValueSource(ints = { 403, 503 })
	void sendGivesStatusCodeWhenARefusalRuleAppliesToAnError(int statusCode) {
		answerText(statusCode, "THROTTLED");

		RequestOutcome outcome = sendWith(new RefusalRule("403", "THROTTLED"), new RefusalRule("503", null));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode, Map.of(),
				new TooManyRequests(null)), outcome);
	}

	@Test
	void sendGivesARefusalWhenAnErrorConditionAppliesToTheSameResponse() {
		answerJson(200, "{\"error\": \"THROTTLED\"}");

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS, ERROR_EXISTS, Optional.empty(), List.of(),
				List.of(), List.of(new RefusalRule("200", "THROTTLED")));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.ERROR_CONDITION, 200, Map.of(),
				new TooManyRequests(null)), outcome);
	}

	@ParameterizedTest
	@ValueSource(ints = { 200, 403 })
	void sendGivesARefusalWithTheTimeOfRetryAfterWhenARefusalRuleApplies(int statusCode) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(statusCode).withHeader("Retry-After", "3").withBody("THROTTLED")));

		RequestOutcome outcome = sendWith(new RefusalRule("200", "THROTTLED"), new RefusalRule("403", "THROTTLED"));

		assertEquals(new TooManyRequests(new RetryAfter.Delay(Duration.ofSeconds(3))), outcome.refusal());
	}

	@Test
	void sendGivesARefusalWithTheTimeOfRetryAfterWhenAnErrorHasItAndNoRefusalRuleApplies() {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(500).withHeader("Retry-After", "3").withBody("busy")));

		RequestOutcome outcome = sendWith(new RefusalRule("500", "THROTTLED"), new RefusalRule("503", null));

		assertEquals(new TooManyRequests(new RetryAfter.Delay(Duration.ofSeconds(3))), outcome.refusal());
	}

	/** The text has an umlaut, so the rule applies only when the client decodes the body as for an error condition. */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("statusCodesAndCharsets")
	void sendGivesARefusalWhenTheBodyDecodedWithItsCharsetHasTheTextOfTheRefusalRule(int statusCode, String contentType,
			Charset charset) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)
			.withHeader("Content-Type", contentType)
			.withBody("Zu viele Anfragen für dieses Konto.".getBytes(charset))));

		RequestOutcome outcome = sendWith(new RefusalRule("200", "für dieses Konto"),
				new RefusalRule("403", "für dieses Konto"));

		assertEquals(new TooManyRequests(null), outcome.refusal());
	}

	static Stream<Arguments> statusCodesAndCharsets() {
		return Stream.of(200, 403)
			.flatMap(statusCode -> charsets()
				.map(charset -> arguments(statusCode, charset.get()[0], charset.get()[1])));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("errorsWithoutAFullBody")
	void sendGivesStatusCodeAndNoRefusalWhenARefusalRuleReadsABodyThatDoesNotComeInFull(String description,
			ResponseDefinitionBuilder response) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(response));

		RequestOutcome outcome = assertTimeout(Duration.ofSeconds(5),
				() -> client.send(get(STATUS_PATH), new RequestLimits(Duration.ofSeconds(2), true, 1024), List.of(),
						Optional.empty(), List.of(), List.of(), List.of(new RefusalRule("403", "THROTTLED"))));

		assertEquals(RequestOutcome.Reason.STATUS_CODE, outcome.reason());
		assertEquals(403, outcome.statusCode());
		assertNull(outcome.refusal(), "the refusal");
	}

	static Stream<Arguments> errorsWithoutAFullBody() {
		return Stream.of(
				arguments("larger than the size limit", aResponse().withStatus(403).withBody("x".repeat(1025))),
				arguments("slower than the time limit",
						aResponse().withStatus(403).withBody("x".repeat(100)).withChunkedDribbleDelay(100, 10_000)));
	}

	/** The page of a proxy can repeat the proxy password, and a refusal by a text tells that the page has this text. */
	@ParameterizedTest(name = "{0}, the text of the rule: {1}")
	@CsvSource({ "403, rateLimitExceeded, false", "403, , true", "200, rateLimitExceeded, true" })
	void sendGivesNoRefusalByATextWhenAnErrorComesThroughAProxyWithCredentials(int statusCode, String text,
			boolean refused) {
		answerText(statusCode, "rateLimitExceeded");

		try (TestProxy proxy = new TestProxy()) {
			RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS, List.of(),
					Optional.of(new RequestProxy(new ProxyAddress("127.0.0.1", proxy.port()), "oc-proxy",
							("Proxy-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8), List.of())),
					List.of(), List.of(), List.of(new RefusalRule(Integer.toString(statusCode), text)));

			assertEquals(refused ? new TooManyRequests(null) : null, outcome.refusal());
			assertEquals(1, proxy.requests().size(), "the requests to the proxy");
		}
	}

	/** A log line can show the outcome. */
	@Test
	void sendGivesAnOutcomeWhoseTextDoesNotShowTheTextOfTheRefusalRuleWhenTheRuleApplies() {
		String text = "Text-" + UUID.randomUUID();
		answerText(200, text);

		RequestOutcome outcome = sendWith(new RefusalRule("200", text));

		assertNotNull(outcome.refusal(), "the refusal");
		assertFalse(outcome.toString().contains(text), "the text of the rule in " + outcome);
		assertFalse(outcome.refusal().toString().contains(text), "the text of the rule in " + outcome.refusal());
	}

	private RequestOutcome sendWith(RefusalRule... rules) {
		return client.send(get(STATUS_PATH), LIMITS, List.of(), Optional.empty(), List.of(), List.of(), List.of(rules));
	}

	private static void answerText(int statusCode, String body) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(
				aResponse().withStatus(statusCode).withHeader("Content-Type", "text/plain").withBody(body)));
	}

	@Test
	void sendGivesTheReasonErrorConditionWithTheStatusCodeWhenAnErrorConditionOfTheResponseApplies() {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"error\": \"locked\"}")));

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, ERROR_EXISTS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.ERROR_CONDITION, 200), outcome);
	}

	/**
	 * The body of 999 nested arrays is small, but a path with 4 deep scans visits each 4 of its levels, which would take
	 * hours and allocates very much memory fast. The memory limit ends it long before the time limit, so the condition
	 * does not apply.
	 */
	@Test
	void sendGivesNoReasonAndTheStatusCodeWhenTheEvaluationOfAnErrorConditionReachesTheMemoryLimit() {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("[".repeat(999) + "]".repeat(999))));
		List<Response> chainedScans = List.of(new Response("200", null, null,
				List.of(new ErrorCondition("body.$..*..*..*..zz", true, null, null))));
		RequestOutcome outcome = assertTimeoutPreemptively(Duration.ofSeconds(15),
				() -> ShortSends.send(client, get(STATUS_PATH), LIMITS, chainedScans));

		assertEquals(new RequestOutcome(null, 200), outcome);
	}

	/**
	 * The only thread of the evaluations is busy until the end of the test, so the evaluation of the error condition
	 * waits in the queue until the time limit ends. The time limit also bounds the evaluation.
	 */
	@Test
	void sendGivesTimeoutWithTheStatusCodeWhenTheEvaluationOfAnErrorConditionDoesNotEndInTheTimeLimit() {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"error\": \"locked\"}")));
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService busy = Executors.newSingleThreadExecutor();
		busy.execute(() -> {
			try {
				release.await(1, TimeUnit.MINUTES);
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			}
		});

		try (EvaluationThreads busyThreads = new EvaluationThreads(busy, () -> 0L)) {
			RequestOutcome outcome = assertTimeoutPreemptively(Duration.ofSeconds(15),
					() -> ShortSends.send(new RequestClient(busyThreads), get(STATUS_PATH), EVALUATION_TIME_LIMIT,
							ERROR_EXISTS));

			assertEquals(new RequestOutcome(RequestOutcome.Reason.TIMEOUT, 200), outcome);
		}
		finally {
			release.countDown();
		}
	}

	/** The body of 1 KB is larger than the size limit of 64 bytes, and its start has the field of the condition. */
	@Test
	void sendGivesTooLargeWithTheStatusCodeWhenTheBodyIsLargerThanTheSizeLimitAndAnErrorConditionWouldApply() {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"error\": \"locked\", \"padding\": \"" + "a".repeat(1024) + "\"}")));
		RequestLimits smallLimit = new RequestLimits(LIMITS.timeout(), true, 64);

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), smallLimit, ERROR_EXISTS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TOO_LARGE, 200), outcome);
	}

	/** The body has 64 or 65 bytes, and the limit of a body that an error condition or a value path reads is 64 bytes. */
	@ParameterizedTest(name = "{0}: {1} bytes")
	@MethodSource("bodiesThatAreRead")
	void sendGivesTooLargeOnlyWhenABodyThatAPathOrAConditionReadsIsLargerThanTheLimitOfAReadBody(String form, int bytes,
			List<Response> responses, List<InvokerPath> valuePaths, RequestOutcome expected) {
		String start = "{\"id\": \"7\", \"padding\": \"";
		answerJson(200, start + "a".repeat(bytes - start.length() - 2) + "\"}");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH),
				withHeldSizes(new HeldSizes(1_000, 64, 1_000)), responses, valuePaths);

		assertEquals(expected, outcome);
	}

	static Stream<Arguments> bodiesThatAreRead() {
		List<Response> contains = List
			.of(new Response("200", null, null, List.of(new ErrorCondition(null, null, null, "no such text"))));
		List<InvokerPath> id = List.of(InvokerPath.parse("body.$.id"));
		RequestOutcome tooLarge = new RequestOutcome(RequestOutcome.Reason.TOO_LARGE, 200);
		RequestOutcome success = new RequestOutcome(null, 200);
		return Stream.of(arguments("a condition with a path", 64, ERROR_EXISTS, List.of(), success),
				arguments("a condition with a path", 65, ERROR_EXISTS, List.of(), tooLarge),
				arguments("a condition without a path", 64, contains, List.of(), success),
				arguments("a condition without a path", 65, contains, List.of(), tooLarge),
				arguments("a value path", 64, List.of(), id, new RequestOutcome(null, 200, Map.of(id.getFirst(), "7"))),
				arguments("a value path", 65, List.of(), id, tooLarge));
	}

	/** No part of the response reads the body, so only the size limit of the response applies. */
	@Test
	void sendGivesNoReasonWhenABodyThatNoPathReadsIsLargerThanTheLimitOfAReadBody() {
		answerJson(200, "{\"padding\": \"" + "a".repeat(1_000) + "\"}");
		InvokerPath mediaType = InvokerPath.parse("header.$.Content-Type");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH),
				withHeldSizes(new HeldSizes(1_000, 64, 1_000)), List.of(), List.of(mediaType));

		assertEquals(new RequestOutcome(null, 200, Map.of(mediaType, "application/json")), outcome);
	}

	/** The 2 values have 10 characters together. */
	@ParameterizedTest(name = "a limit of {0} characters")
	@ValueSource(ints = { 9, 10 })
	void sendGivesNoValueWhenTheTextsOfTheValuePathsHaveMoreCharactersThanTheLimitOfTheStepValues(int limit) {
		answerJson(200, "{\"first\": \"12345\", \"second\": \"67890\"}");
		InvokerPath first = InvokerPath.parse("body.$.first");
		InvokerPath second = InvokerPath.parse("body.$.second");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH),
				withHeldSizes(new HeldSizes(1_000, 1_000, limit)), List.of(), List.of(first, second));

		assertEquals(limit == 10 ? new RequestOutcome(null, 200, Map.of(first, "12345", second, "67890"))
				: new RequestOutcome(RequestOutcome.Reason.NO_VALUE, 200), outcome);
	}

	/** A run gives no held sizes, so an error condition reads a body up to the size limit of the response. */
	@Test
	void sendReadsALargeBodyForAnErrorConditionWhenTheLimitsAreTheOnesOfARun() {
		answerJson(200, "a".repeat(3 * 1024 * 1024) + "locked");
		List<Response> locked = List
			.of(new Response("200", null, null, List.of(new ErrorCondition(null, null, null, "locked"))));

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, locked);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.ERROR_CONDITION, 200), outcome);
	}

	/**
	 * The status and the header with the text of the condition come in time, but the slow body of 100 chunks of 1 byte
	 * ends 10 seconds after the request, after the time limit of 2 seconds.
	 */
	@Test
	void sendGivesTimeoutWithTheStatusCodeWhenTheBodyDoesNotComeInFullInTheTimeLimitAndAnErrorConditionWouldApply() {
		int slowChunks = 100;
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("X-Desk-State", "locked")
			.withBody("a".repeat(slowChunks))
			.withChunkedDribbleDelay(slowChunks, 10_000)));
		RequestLimits shortTimeLimit = new RequestLimits(Duration.ofSeconds(2), true, LIMITS.maxResponseBodyBytes());
		List<Response> responses = List.of(new Response("200", null, null,
				List.of(new ErrorCondition("header.$['X-Desk-State']", null, "locked", null))));

		RequestOutcome outcome = assertTimeout(Duration.ofSeconds(5),
				() -> ShortSends.send(client, get(STATUS_PATH), shortTimeLimit, responses),
				"the send must end at the time limit, before the full body");

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TIMEOUT, 200), outcome);
	}

	/**
	 * The text of the condition has an umlaut, so the condition applies only when the client decodes the body with the
	 * charset of the header {@code Content-Type}, and with UTF-8 when the header names no charset.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("charsets")
	void sendGivesTheReasonErrorConditionWhenTheBodyDecodedWithItsCharsetHoldsTheTextOfAContainsWithoutAPath(
			String contentType, Charset charset) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", contentType)
			.withBody("Die Störung in Zürich dauert an.".getBytes(charset))));
		List<Response> responses = List.of(
				new Response("200", null, null, List.of(new ErrorCondition(null, null, null, "Störung in Zürich"))));

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, responses);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.ERROR_CONDITION, 200), outcome);
	}

	static Stream<Arguments> charsets() {
		return Stream.of(arguments("text/plain; charset=ISO-8859-1", StandardCharsets.ISO_8859_1),
				arguments("text/plain", StandardCharsets.UTF_8));
	}

	/**
	 * No error condition reads the body, but the value paths do, so the client keeps the body. A number, {@code true}
	 * and {@code false} give their JSON text.
	 */
	@Test
	void sendGivesTheTextOfEachValuePathWhenTheResponseIs2xxWithAJsonBody() {
		String token = "Token-" + UUID.randomUUID();
		answerJson(200, "{\"access_token\": \"" + token + "\", \"expires_in\": 3600, \"admin\": true,"
				+ " \"locked\": false}");
		InvokerPath text = InvokerPath.parse("body.$.access_token");
		InvokerPath number = InvokerPath.parse("body.$.expires_in");
		InvokerPath yes = InvokerPath.parse("body.$.admin");
		InvokerPath no = InvokerPath.parse("body.$.locked");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, List.of(),
				List.of(text, number, yes, no));

		assertEquals(new RequestOutcome(null, 200, Map.of(text, token, number, "3600", yes, "true", no, "false")),
				outcome);
	}

	/** The optional path finds a number, and its text is in the outcome with the text of the value path. */
	@Test
	void sendGivesTheTextOfTheOptionalPathWhenTheOptionalPathFindsAValue() {
		String token = "Token-" + UUID.randomUUID();
		answerJson(200, "{\"access_token\": \"" + token + "\", \"expires_in\": 3600}");
		InvokerPath required = InvokerPath.parse("body.$.access_token");
		InvokerPath optional = InvokerPath.parse("body.$.expires_in");

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS, List.of(), Optional.empty(), List.of(required),
				List.of(optional), List.of());

		assertEquals(new RequestOutcome(null, 200, Map.of(required, token, optional, "3600")), outcome);
	}

	/** The optional path finds an object, null or nothing: it gives no text and no reason, and the value path stays. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("responsesWithoutAnOptionalValue")
	void sendGivesNoReasonAndNoTextOfTheOptionalPathWhenTheOptionalPathFindsNoTextNumberOrBoolean(String form,
			String body) {
		answerJson(200, body);
		InvokerPath required = InvokerPath.parse("body.$.access_token");

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS, List.of(), Optional.empty(), List.of(required),
				List.of(InvokerPath.parse("body.$.expires_in")), List.of());

		assertEquals(new RequestOutcome(null, 200, Map.of(required, "T-1")), outcome);
	}

	static Stream<Arguments> responsesWithoutAnOptionalValue() {
		return Stream.of(arguments("an object", "{\"access_token\": \"T-1\", \"expires_in\": {\"seconds\": 1}}"),
				arguments("an array", "{\"access_token\": \"T-1\", \"expires_in\": [1]}"),
				arguments("a JSON null", "{\"access_token\": \"T-1\", \"expires_in\": null}"),
				arguments("no match", "{\"access_token\": \"T-1\"}"));
	}

	/** The value path finds nothing, so the optional path does not help: the request fails with NO_VALUE. */
	@Test
	void sendGivesNoValueWhenAValuePathFindsNothingAlsoWhenTheOptionalPathFindsAValue() {
		answerJson(200, "{\"expires_in\": 3600}");

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS, List.of(), Optional.empty(),
				List.of(InvokerPath.parse("body.$.access_token")), List.of(InvokerPath.parse("body.$.expires_in")),
				List.of());

		assertEquals(new RequestOutcome(RequestOutcome.Reason.NO_VALUE, 200), outcome);
	}

	/** A header name in a path is not case-sensitive, and the response has no body. */
	@Test
	void sendGivesTheValueOfTheHeaderWhenAValuePathReadsAHeader() {
		String session = "Session-" + UUID.randomUUID();
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(204).withHeader("X-Session", session)));
		InvokerPath header = InvokerPath.parse("header.$['x-session']");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, List.of(), List.of(header));

		assertEquals(new RequestOutcome(null, 204, Map.of(header, session)), outcome);
	}

	/** The path {@code header.$.cookies} gives the name=value part of each header {@code Set-Cookie}, with "; ". */
	@Test
	void sendGivesTheNameValuePairsOfEachSetCookieHeaderWhenAValuePathIsHeaderCookies() {
		String session = "S-" + UUID.randomUUID();
		String csrf = "C-" + UUID.randomUUID();
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Set-Cookie", "session=" + session + "; Path=/; HttpOnly", "csrf=" + csrf + "; Secure")));
		InvokerPath cookies = InvokerPath.parse("header.$.cookies");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, List.of(), List.of(cookies));

		assertEquals(new RequestOutcome(null, 200, Map.of(cookies, "session=" + session + "; csrf=" + csrf)), outcome);
	}

	/** The first value path finds a text, and the second finds no text, number, true or false. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("responsesWithoutAValue")
	void sendGivesNoValueWithTheStatusCodeAndNoValuesWhenAValuePathFindsNoTextNumberOrBoolean(String form,
			String contentType, String body) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(200).withHeader("Content-Type", contentType).withBody(body)));

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, List.of(),
				List.of(InvokerPath.parse("body.$.token_type"), InvokerPath.parse("body.$.access_token")));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.NO_VALUE, 200), outcome);
	}

	static Stream<Arguments> responsesWithoutAValue() {
		String json = "application/json";
		return Stream.of(
				arguments("an object", json, "{\"token_type\": \"Bearer\", \"access_token\": {\"value\": \"T-1\"}}"),
				arguments("an array", json, "{\"token_type\": \"Bearer\", \"access_token\": [\"T-1\"]}"),
				arguments("a JSON null", json, "{\"token_type\": \"Bearer\", \"access_token\": null}"),
				arguments("no match", json, "{\"token_type\": \"Bearer\", \"token\": \"T-1\"}"),
				arguments("a body that is not JSON", json, "token_type=Bearer&access_token=T-1"),
				arguments("a JSON text with a media type that is not JSON", "text/plain",
						"{\"token_type\": \"Bearer\", \"access_token\": \"T-1\"}"));
	}

	/**
	 * The body has 1 MB of padding after the field, so a path {@code body.$} does not read it, and the value path
	 * finds no value. The body is below the size limit of the request.
	 */
	@Test
	void sendGivesNoValueWithTheStatusCodeWhenTheJsonBodyIsLargerThanTheLimitOfAPath() {
		answerJson(200, "{\"access_token\": \"T-1\", \"padding\": \"" + "a".repeat(1024 * 1024) + "\"}");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, List.of(),
				List.of(InvokerPath.parse("body.$.access_token")));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.NO_VALUE, 200), outcome);
	}

	/** The body has the value, but the request failed, so the outcome has no value. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 401, 500 })
	void sendGivesTheReasonStatusCodeAndNoValuesWhenTheStatusCodeIsOutside2xx(int statusCode) {
		answerJson(statusCode, "{\"access_token\": \"Token-" + UUID.randomUUID() + "\"}");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, List.of(),
				List.of(InvokerPath.parse("body.$.access_token")));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode), outcome);
	}

	/** The error condition comes before the value paths, and the body has the value too. */
	@Test
	void sendGivesTheReasonErrorConditionAndNoValuesWhenAnErrorConditionAppliesAndAValuePathFindsAValue() {
		answerJson(200, "{\"error\": \"locked\", \"access_token\": \"Token-" + UUID.randomUUID() + "\"}");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, ERROR_EXISTS,
				List.of(InvokerPath.parse("body.$.access_token")));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.ERROR_CONDITION, 200), outcome);
	}

	/**
	 * The only thread of the evaluations is busy until the end of the test, so the evaluation of the value path waits
	 * in the queue until the time limit ends. The time limit of the request also bounds the value paths.
	 */
	@Test
	void sendGivesTimeoutWithTheStatusCodeAndNoValuesWhenTheEvaluationOfAValuePathDoesNotEndInTheTimeLimit() {
		answerJson(200, "{\"access_token\": \"Token-" + UUID.randomUUID() + "\"}");
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService busy = Executors.newSingleThreadExecutor();
		busy.execute(() -> {
			try {
				release.await(1, TimeUnit.MINUTES);
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			}
		});

		try (EvaluationThreads busyThreads = new EvaluationThreads(busy, () -> 0L)) {
			RequestOutcome outcome = assertTimeoutPreemptively(Duration.ofSeconds(15),
					() -> ShortSends.send(new RequestClient(busyThreads), get(STATUS_PATH), EVALUATION_TIME_LIMIT,
							List.of(), List.of(InvokerPath.parse("body.$.access_token"))));

			assertEquals(new RequestOutcome(RequestOutcome.Reason.TIMEOUT, 200), outcome);
		}
		finally {
			release.countDown();
		}
	}

	/** The outcome holds the token for the caller, and a log line of the outcome must not show it. */
	@Test
	void sendGivesAnOutcomeWhoseTextShowsNoValueWhenAValuePathFindsAToken() {
		String token = "Token-" + UUID.randomUUID();
		answerJson(200, "{\"access_token\": \"" + token + "\"}");
		InvokerPath path = InvokerPath.parse("body.$.access_token");

		RequestOutcome outcome = ShortSends.send(client, get(STATUS_PATH), LIMITS, List.of(), List.of(path));

		assertEquals(Map.of(path, token), outcome.values(), "the values of the outcome");
		assertFalse(outcome.toString().contains(token), "the token in " + outcome);
	}

	/** The test proxy forwards the request to the external system and the response back. */
	@Test
	void sendGivesTheTextOfTheValuePathWhenTheRequestGoesThroughAProxy() {
		String token = "Token-" + UUID.randomUUID();
		answerJson(200, "{\"access_token\": \"" + token + "\"}");
		InvokerPath path = InvokerPath.parse("body.$.access_token");

		try (TestProxy proxy = new TestProxy()) {
			RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS, List.of(),
					Optional.of(new RequestProxy(new ProxyAddress("127.0.0.1", proxy.port()), null, null, List.of())),
					List.of(path), List.of(), List.of());

			assertEquals(new RequestOutcome(null, 200, Map.of(path, token)), outcome);
			assertEquals(1, proxy.requests().size(), "the requests to the proxy");
		}
	}

	/** The limits of the tests, with other sizes in the memory. */
	private static RequestLimits withHeldSizes(HeldSizes held) {
		return new RequestLimits(LIMITS.timeout(), true, LIMITS.maxResponseBodyBytes(), held);
	}

	/** The external system answers each request with the status code and the JSON body. */
	private static void answerJson(int statusCode, String body) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(
				aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body)));
	}

	/** The external system answers each request with the status code and a short JSON body. */
	private static void answer(int statusCode) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)
			.withHeader("Content-Type", "application/json")
			.withBody(statusCode == 204 ? "" : "{\"state\": \"answered\"}")));
		externalSystem.stubFor(any(urlPathEqualTo("/teams/7/status")).willReturn(aResponse().withStatus(statusCode)));
	}

	/** A {@code GET} request to the path of the external system, without a header and without a body. */
	private static PreparedRequest get(String path) {
		return new PreparedRequest("GET", urlOf(path), Map.of(), null);
	}

	/** The URL of the path and the query on the external system. */
	private static URI urlOf(String pathAndQuery) {
		return URI.create("http://127.0.0.1:" + externalSystem.port() + pathAndQuery);
	}

	/** A notifier without output. */
	private static final class Silent implements Notifier {

		@Override
		public void info(String message) {
		}

		@Override
		public void error(String message) {
		}

		@Override
		public void error(String message, Throwable cause) {
		}

	}

}
