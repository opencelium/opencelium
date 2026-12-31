package io.opencelium.execution.node;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.request.TooManyRequests;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeTurn;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithTurns;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withTimeLimit;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// Each next request to 1 path of the external system gets the next response of the test, and a request after the last
/// one gets the status code 404. So a repeat too many changes the result.
@Timeout(60)
class NodeRepeatTest {

	private static final String ALIAS = "createCI_1";

	private static final String LOGIN = "POST /login";

	private static final String CREATE = "POST /objects?type=server";

	private static final String REQUEST_ID = "{#global.requestId}";

	private static final RefusalRule THROTTLED = new RefusalRule("200", "THROTTLED");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final NodeAction action = actionWith(EVALUATION_THREADS, clock);

	private final RunKeptValues kept = new RunKeptValues(clock);

	private final FakeWait wait = new FakeWait(clock);

	private final FakeRunValues values = new FakeRunValues().withValue(REQUEST_ID, "4711");

	private final FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password",
			"Password-" + UUID.randomUUID());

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
	void forgetTheRequestsAndAnswerTheLogin() {
		externalSystem.resetAll();
		externalSystem.stubFor(any(urlPathEqualTo("/login")).willReturn(aToken()));
	}

	@ParameterizedTest
	@EnumSource
	void sendRepeatsTheSameRequestAndGivesDoneWhenOnlyTheFirstTryGets503(Kind kind) {
		answerInOrder("/objects", busy(), created());

		NodeResult result = execute(withRetry(createCI(kind), 3, 5));

		assertEquals(201, assertInstanceOf(NodeResult.Done.class, result).response().statusCode());
		assertEquals(1, result.repeats());
		assertEquals(List.of(Duration.ofSeconds(5)), wait.lengths());
		List<String> requests = requestsFor("/objects").stream().map(NodeRepeatTest::fullTextOf).toList();
		assertEquals(2, requests.size(), "the requests");
		assertEquals(requests.getFirst(), requests.getLast());
	}

	/// The values of the run can be large, and a script can give another result the next time.
	@ParameterizedTest
	@EnumSource
	void sendAsksForNoValueOfTheRunAfterTheFirstTryWhenItRepeatsTheRequest(Kind kind) {
		answerInOrder("/objects", busy(), created());
		List<String> questionsBeforeTheWait = new ArrayList<>();
		wait.during(() -> questionsBeforeTheWait.addAll(values.questions()));

		NodeResult result = execute(withRetry(createCI(kind), 3, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertTrue(questionsBeforeTheWait.contains(REQUEST_ID), "the first try has the value");
		assertEquals(questionsBeforeTheWait, values.questions());
	}

	@ParameterizedTest
	@ValueSource(ints = { 408, 429, 500, 502, 503, 504 })
	void sendRepeatsTheRequestWhenTheStatusCodeCanChange(int statusCode) {
		answerInOrder("/objects", json(statusCode, "{}"), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 2, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(List.of(CREATE, CREATE), requestsAtTheExternalSystem());
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("triesWithoutAResponse")
	void sendRepeatsTheRequestWhenTheFirstTryGetsNoResponse(Kind kind, String description,
			ResponseDefinitionBuilder first) {
		answerInOrder("/objects", first, created());

		NodeResult result = execute(withTimeLimit(withRetry(createCI(kind), 2, 5), 2));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(2, requestsFor("/objects").size(), "the requests");
	}

	/// The time limit of the node is 2 seconds.
	static Stream<Arguments> triesWithoutAResponse() {
		return Stream.of(Kind.values())
			.flatMap(kind -> Stream.of(arguments(kind, "timeout", created().withFixedDelay(5_000)),
					arguments(kind, "no-connection", aResponse().withFault(Fault.EMPTY_RESPONSE))));
	}

	@ParameterizedTest
	@EnumSource
	void sendGivesTheFailedRequestOfTheThirdTryWhenEachOf3TriesGets503(Kind kind) {
		answerInOrder("/objects", json(503, "{ \"try\": 1 }"), json(503, "{ \"try\": 2 }"), json(503, "{ \"try\": 3 }"));

		NodeResult result = execute(withRetry(createCI(kind), 3, 1));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(503, failed.statusCode()),
				() -> assertEquals("{ \"try\": 3 }", failed.readableResponse().orElseThrow().body()),
				() -> assertEquals(2, failed.repeats()),
				() -> assertNamesTheNumberOfTries(3, failed));
		assertEquals(3, requestsFor("/objects").size(), "the requests");
		assertEquals(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2)), wait.lengths());
	}

	@ParameterizedTest(name = "{0} tries and {1} seconds")
	@MethodSource("waits")
	void sendMakesEachWait2TimesAsLongUpTo3600SecondsWhenEachTryGets503(int maxAttempts, int delaySeconds, int repeats,
			List<Duration> expected) {
		externalSystem.stubFor(any(urlPathEqualTo("/objects")).willReturn(busy()));

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), maxAttempts, delaySeconds));

		assertEquals(repeats, result.repeats());
		assertEquals(maxAttempts, requestsFor("/objects").size(), "the requests");
		assertEquals(expected, wait.lengths());
	}

	static Stream<Arguments> waits() {
		return Stream.of(arguments(2, 1, 1, seconds(1)), arguments(4, 5, 3, seconds(5, 10, 20)),
				arguments(10, 300, 9, seconds(300, 600, 1_200, 2_400, 3_600, 3_600, 3_600, 3_600, 3_600)));
	}

	/// A stop can also come after the answer of the wait, but before the request of the next try.
	@ParameterizedTest(name = "{0}, the wait answers that the run goes on: {1}")
	@CsvSource({ "OPERATION, false", "OPERATION, true", "REQUEST, false", "REQUEST, true" })
	void sendGivesTheFailureOfTheLastTryWithoutASecondRequestWhenTheRunStopsBeforeTheNextTry(Kind kind,
			boolean theRunGoesOn) {
		answerInOrder("/objects", busy(), created());
		RunStop stop = new RunStop();
		wait.during(stop::set);
		wait.answers(theRunGoesOn);

		NodeResult result = sendWithRepeats(action, withRetry(createCI(kind), 3, 5), List.of(), values, kept, secrets,
				stop, wait);

		assertEquals(1, requestsFor("/objects").size(), "the requests");
		assertEquals(seconds(5), wait.lengths());
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(503, failed.statusCode()), () -> assertEquals(0, failed.repeats()));
	}

	@Test
	void sendGivesTheFailedRequestOfTheSecondTryWhenItsStatusCodeIs404() {
		answerInOrder("/objects", busy(), json(404, "{ \"error\": \"no type\" }"), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 5, 1));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(404, failed.statusCode()),
				() -> assertEquals("{ \"error\": \"no type\" }", failed.readableResponse().orElseThrow().body()),
				() -> assertEquals(1, failed.repeats()),
				() -> assertNamesTheNumberOfTries(2, failed));
		assertEquals(2, requestsFor("/objects").size(), "the requests");
	}

	@ParameterizedTest
	@EnumSource
	void sendKeepsTheLastStatusCodeOfTheNodeWhenTheLastTryGetsNoResponse(Kind kind) {
		answerInOrder("/objects", busy(), aResponse().withFault(Fault.EMPTY_RESPONSE));

		NodeResult result = execute(withRetry(createCI(kind), 2, 5));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.NO_CONNECTION, failed.code()),
				() -> assertNull(failed.statusCode(), "the status code of the last try"),
				() -> assertEquals(503, failed.lastStatusCode()));
	}

	@ParameterizedTest
	@ValueSource(ints = { 302, 400, 401, 403, 404, 409, 501, 505 })
	void sendSendsNoSecondRequestWhenTheSameRequestWouldFailAgain(int statusCode) {
		answerInOrder("/objects", json(statusCode, "{}"), created());

		assertFailedWithoutARepeat(NodeErrorCode.STATUS_CODE, execute(withRetry(createCI(Kind.REQUEST), 3, 5)));

		assertEquals(List.of(CREATE), requestsAtTheExternalSystem());
	}

	@Test
	void sendSendsNoSecondRequestWhenAnErrorConditionApplies() {
		answerInOrder("/objects", json(200, "{ \"error\": \"no type\" }"), created());
		NodeConnectorFixture connector = aConnector().withResponses(response("200", exists("body.$.error")));

		assertFailedWithoutARepeat(NodeErrorCode.ERROR_CONDITION, execute(withRetry(createCI(connector), 3, 5)));

		assertEquals(List.of(LOGIN, CREATE), requestsAtTheExternalSystem());
	}

	/// The certificate of the external system is self-signed.
	@Test
	void sendSendsNoSecondRequestWhenTheTlsConnectionFails() {
		NodeInput node = node(ALIAS, "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"https://127.0.0.1:"
				+ externalSystem.httpsPort() + "/objects\" }");

		assertFailedWithoutARepeat(NodeErrorCode.TLS, execute(withRetry(node, 3, 5)));
	}

	/// No server listens on the port of the proxy. Without a proxy, such a port gives `no-connection`, which repeats.
	@Test
	void sendSendsNoSecondRequestWhenTheProxyIsNotAvailable() {
		TestProxy closed = new TestProxy();
		closed.close();
		FakeNodeSecrets withTheProxy = FakeNodeSecrets.withProxy(() -> Optional.of(new RequestProxy(
				new ProxyAddress("127.0.0.1", closed.port()), null, null, List.of())));

		assertFailedWithoutARepeat(NodeErrorCode.PROXY, sendWithRepeats(action, withRetry(createCI(Kind.REQUEST), 3, 5),
				List.of(), values, kept, withTheProxy, wait));

		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	@ParameterizedTest
	@EnumSource
	void sendSendsNoSecondRequestWhenTheNodeHasNoRetryAndGets503(Kind kind) {
		answerInOrder("/objects", busy(), created());

		assertFailedWithoutARepeat(NodeErrorCode.STATUS_CODE, execute(createCI(kind)));

		assertEquals(1, requestsFor("/objects").size(), "the requests");
	}

	@Test
	void sendGivesEachExecutionItsOwnTriesWhenALoopExecutesTheNode2Times() {
		answerInOrder("/objects", busy(), created(), busy(), created());
		NodeInput node = withRetry(createCI(Kind.REQUEST), 2, 5);

		NodeResult first = sendWithRepeats(action, node, List.of(0), values, kept, secrets, wait);
		NodeResult second = sendWithRepeats(action, node, List.of(1), values, kept, secrets, wait);

		assertInstanceOf(NodeResult.Done.class, first, "the first round");
		assertInstanceOf(NodeResult.Done.class, second, "the second round");
		assertEquals(List.of(1, 1), List.of(first.repeats(), second.repeats()));
		assertEquals(seconds(5, 5), wait.lengths());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("failedSteps")
	void sendSendsTheAuthenticationStepAgainWhenItHasAFailureWithARepeat(String description,
			ResponseDefinitionBuilder first) {
		answerInOrder("/login", first, aToken());
		answerInOrder("/objects", created());

		NodeResult result = execute(withRetry(createCI(aConnector()), 2, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(List.of(LOGIN, LOGIN, CREATE), requestsAtTheExternalSystem());
		assertEquals(seconds(5), wait.lengths());
	}

	static Stream<Arguments> failedSteps() {
		return Stream.of(arguments("status-code 503", busy()),
				arguments("no-connection", aResponse().withFault(Fault.EMPTY_RESPONSE)));
	}

	@Test
	void sendGivesTheAuthenticationStepOfTheLastTryWhenItFailsInEachTry() {
		answerInOrder("/login", busy(), json(502, "{}"));

		NodeResult result = execute(withRetry(createCI(aConnector()), 2, 5));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals("login", failed.step()), () -> assertEquals(502, failed.statusCode()),
				() -> assertNull(failed.response(), "the response"), () -> assertEquals(1, failed.repeats()),
				() -> assertNamesTheNumberOfTries(2, failed));
		assertEquals(List.of(LOGIN, LOGIN), requestsAtTheExternalSystem());
	}

	@Test
	void sendSendsNoSecondRequestWhenTheAuthenticationStepGets404() {
		answerInOrder("/login", json(404, "{}"), aToken());

		assertFailedWithoutARepeat(NodeErrorCode.STATUS_CODE, execute(withRetry(createCI(aConnector()), 3, 5)));

		assertEquals(List.of(LOGIN), requestsAtTheExternalSystem());
	}

	/// The second try gets 401 for the token of the first one, and sends the login again. The third try gets 401 too.
	@Test
	void sendSendsTheStepsAgainAfter401Only1TimeForAllTriesWhen2TriesGetIt() {
		answerInOrder("/objects", busy(), json(401, "{}"), busy(), json(401, "{}"), created());

		NodeResult result = execute(withRetry(createCI(aConnector()), 5, 5));

		assertEquals(401, assertInstanceOf(NodeResult.FailedRequest.class, result).statusCode());
		assertEquals(2, result.repeats());
		assertEquals(List.of(LOGIN, CREATE, CREATE, LOGIN, CREATE, CREATE), requestsAtTheExternalSystem());
		assertEquals(seconds(5, 10), wait.lengths());
	}

	@Test
	void sendSendsTheLoginAgainWhenTheLifetimeOfTheTokenEndsInTheWait() {
		answerInOrder("/objects", busy(), created());

		NodeResult result = execute(withRetry(createCI(aConnector().withLifetime("token", 60)), 2, 61));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of(LOGIN, CREATE, LOGIN, CREATE), requestsAtTheExternalSystem());
	}

	/// The other node must end during the wait. After 10 seconds, it would send the step also without its turn.
	@Test
	void sendLetsAnotherNodeSendTheSameAuthenticationStepWhenTheNodeWaits() {
		answerInOrder("/login", busy(), aToken());
		answerInOrder("/objects", created());
		answerInOrder("/racks", json(200, "{}"));
		NodeConnectorFixture connector = aConnector().withLifetime("token", 3_600);
		List<NodeResult> ofTheOtherNode = new ArrayList<>();
		wait.during(() -> ofTheOtherNode.add(executeOnAnotherThread(node("getRacks_1",
				operationOf("GET", "{url}/racks", "\"request\": { \"header\": { \"Authorization\": \"{bearer}\" } }"),
				connector.build()))));

		NodeResult result = execute(withRetry(createCI(connector), 2, 5));

		assertInstanceOf(NodeResult.Done.class, ofTheOtherNode.getFirst(), "the other node");
		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of(LOGIN, LOGIN, "GET /racks", CREATE), requestsAtTheExternalSystem());
	}

	/// The other node sends the token in the query, where a line break is correct. In a header, it is not.
	@Test
	void sendGivesAFailedRequestAndNoIncorrectNodeWhenAFieldIsIncorrectOnlyInTheSecondTry() {
		answerInOrder("/login", busy(), json(200, "{ \"token\": \"hidden4711\\nX-Admin: 1\" }"));
		answerInOrder("/objects", created());
		answerInOrder("/racks", json(200, "{}"));
		NodeConnectorFixture connector = aConnector().withLifetime("token", 3_600);
		wait.during(() -> executeOnAnotherThread(node("getRacks_1",
				operationOf("GET", "{url}/racks", "\"request\": { \"query\": { \"key\": \"{token}\" } }"),
				connector.build())));

		NodeResult result = execute(withRetry(createCI(connector), 2, 5));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertEquals(NodeErrorCode.INCORRECT_VALUE, failed.code());
		assertFalse(failed.message().contains("hidden4711"), "the token in " + failed.message());
		assertEquals(1, requestsFor("/racks").size(), "the request of the other node");
		assertEquals(List.of(), requestsFor("/objects"));
	}

	@ParameterizedTest
	@EnumSource
	void sendWaitsForTheTimeOfRetryAfterWhenTheFirstTryGets429(Kind kind) {
		answerInOrder("/objects", limited("3"), created());

		NodeResult result = execute(withRetry(createCI(kind), 3, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(seconds(3), wait.lengths());
	}

	@Test
	void sendWaitsForTheTimeOfRetryAfterWhenAHeaderOfTheNodeHasASecretGlobalVariable() {
		answerInOrder("/objects", limited("3"), created());
		values.withSecret("{#global.token}", "Secret-" + UUID.randomUUID());
		NodeInput node = withSecretVariable(node(ALIAS, """
				{ "type": "request", "method": "POST", "url": "%s/objects",
				  "request": { "header": { "Authorization": "Bearer {#global.token}" } } }""".formatted(systemUrl())),
				"token", systemUrl());

		NodeResult result = execute(withRetry(node, 3, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(seconds(3), wait.lengths());
	}

	/// HTTP has these 3 forms of a date.
	@Test
	void sendWaitsUntilTheDateOfRetryAfterWhenEachOf3TriesGetsALaterDate() {
		answerInOrder("/objects", limited("Wed, 02 Jan 2030 02:00:10 GMT"), limited("Wednesday, 02-Jan-30 02:00:30 GMT"),
				limited("Wed Jan  2 02:01:00 2030"), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 4, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(seconds(10, 20, 30), wait.lengths());
	}

	@Test
	void sendWaitsForTheTimeOfRetryAfterWhenTheBodyOfA200DoesNotComeInTheTimeLimit() {
		answerInOrder("/objects",
				json(200, "x".repeat(100)).withHeader("Retry-After", "3").withChunkedDribbleDelay(100, 10_000), created());

		NodeResult result = execute(withTimeLimit(withRetry(createCI(Kind.REQUEST), 2, 5), 2));

		assertEquals(201, assertInstanceOf(NodeResult.Done.class, result).response().statusCode());
		assertEquals(1, result.repeats());
		assertEquals(seconds(3), wait.lengths());
	}

	@Test
	void sendReplacesOnly1WaitWhenOnlyTheSecondOf3FailedTriesHasRetryAfter() {
		answerInOrder("/objects", busy(), busy().withHeader("Retry-After", "3"), busy(), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 4, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(seconds(5, 3, 20), wait.lengths());
	}

	@Test
	void sendWaitsItsOwnTimeOnlyWhenRetryAfterIsIncorrect() {
		answerInOrder("/objects", limited("soon"), limited("3"), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 3, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(seconds(5, 3), wait.lengths());
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "Tue, 01 Jan 2030 02:00:00 GMT" })
	void sendRepeatsTheRequestWithoutATimeToWaitWhenTheTimeOfRetryAfterIsOver(String header) {
		answerInOrder("/objects", limited(header), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 2, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(seconds(0), wait.lengths());
	}

	@ParameterizedTest
	@ValueSource(strings = { "3600", "Wed, 02 Jan 2030 03:00:00 GMT" })
	void sendWaitsForTheTimeOfRetryAfterWhenItIsExactly3600Seconds(String header) {
		answerInOrder("/objects", limited(header), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 2, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(seconds(3_600), wait.lengths());
	}

	@ParameterizedTest
	@ValueSource(strings = { "3601", "99999999999999999999", "Wed, 02 Jan 2030 03:00:01 GMT" })
	void sendSendsNoSecondRequestWhenTheTimeOfRetryAfterIsLongerThan3600Seconds(String header) {
		answerInOrder("/objects", limited(header), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 3, 5));

		assertFailedWithoutARepeat(NodeErrorCode.STATUS_CODE, result);
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(429, failed.statusCode()),
				() -> assertEquals("{ \"error\": \"too many requests\" }", failed.readableResponse().orElseThrow().body()),
				() -> assertFalse(failed.message().contains(header), "the header in " + failed.message()));
		assertEquals(1, requestsFor("/objects").size(), "the requests");
	}

	@Test
	void sendGivesTheFailureOfTheSecondTryWhenOnlyItsRetryAfterIsLongerThan3600Seconds() {
		answerInOrder("/objects", busy(), limited("3601"), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 3, 5));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(429, failed.statusCode()), () -> assertEquals(1, failed.repeats()),
				() -> assertNamesTheNumberOfTries(2, failed));
		assertEquals(2, requestsFor("/objects").size(), "the requests");
		assertEquals(seconds(5), wait.lengths());
	}

	@Test
	void sendSendsNoThirdRequestWhenTheSecondTryGets404WithRetryAfter() {
		answerInOrder("/objects", limited("3"), json(404, "{}").withHeader("Retry-After", "3"), created());

		NodeResult result = execute(withRetry(createCI(Kind.REQUEST), 5, 5));

		assertEquals(404, assertInstanceOf(NodeResult.FailedRequest.class, result).statusCode());
		assertEquals(2, requestsFor("/objects").size(), "the requests");
		assertEquals(seconds(3), wait.lengths());
	}

	/// With an effect of the header of the login, the node would fail without a repeat.
	@Test
	void sendUsesRetryAfterOfTheNodeAndNotOfItsAuthenticationStepWhenBothGet429() {
		answerInOrder("/login", limited("4000"), aToken());
		answerInOrder("/objects", limited("3"), created());

		NodeResult result = execute(withRetry(createCI(aConnector()), 3, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of(LOGIN, LOGIN, CREATE, CREATE), requestsAtTheExternalSystem());
		assertEquals(seconds(5, 3), wait.lengths());
	}

	@ParameterizedTest
	@ValueSource(ints = { 400, 403, 404, 409, 501, 505 })
	void sendRepeatsTheRequestOfAnOperationNodeAfterTheTimeOfRetryAfterWhenItsStatusCodeHasNoRepeatElse(int statusCode) {
		answerInOrder("/objects", json(statusCode, "{}").withHeader("Retry-After", "3"), created());

		NodeResult result = execute(withRetry(createCI(Kind.OPERATION), 2, 5));

		assertEquals(201, assertInstanceOf(NodeResult.Done.class, result).response().statusCode());
		assertEquals(1, result.repeats());
		assertEquals(seconds(3), wait.lengths());
	}

	/// The header has no effect on the repeats of the node when only its authentication step gets it.
	@Test
	void sendSendsTheAuthenticationStepAgainWhenItGets403WithRetryAfter() {
		answerInOrder("/login", json(403, "{}").withHeader("Retry-After", "3"), aToken());
		answerInOrder("/objects", created());

		NodeResult result = execute(withRetry(createCI(aConnector()), 2, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(List.of(LOGIN, LOGIN, CREATE), requestsAtTheExternalSystem());
		assertEquals(seconds(5), wait.lengths());
	}

	/// The run has the token of an earlier node. The first 401 only gets the automatic repeat with a new token.
	@Test
	void sendStartsANextTryWhenTheAutomaticRepeatAfter401Gets401WithRetryAfterToo() {
		ResponseDefinitionBuilder refused = json(401, "{}").withHeader("Retry-After", "3");
		answerInOrder("/objects", created(), refused, refused, created());
		NodeInput node = withRetry(createCI(aConnector().withLifetime("token", 3_600)), 2, 5);
		execute(node);

		NodeResult result = execute(node);

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(4, requestsFor("/objects").size(), "the requests of the 2 nodes");
		assertEquals(seconds(3), wait.lengths());
	}

	@ParameterizedTest(name = "{0}, Retry-After: {1}")
	@CsvSource(value = { "429, NONE", "429, 735192", "403, 735192" }, nullValues = "NONE")
	void sendTellsOfTooManyRequestsAndHidesTheTimeWhenAnOperationNodeWithoutRetryIsRefused(int statusCode,
			@Nullable String retryAfter) {
		ResponseDefinitionBuilder refused = json(statusCode, "{}");
		answerInOrder("/objects", retryAfter == null ? refused : refused.withHeader("Retry-After", retryAfter), created());

		NodeResult result = execute(createCI(Kind.OPERATION));

		assertFailedWithoutARepeat(NodeErrorCode.STATUS_CODE, result);
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertEquals(statusCode, failed.statusCode());
		assertTrue(failed.message().contains(ALIAS), "the node in " + failed.message());
		assertTellsOfTooManyRequests(failed);
	}

	@Test
	void sendSendsNoSecondRequestWhenAnOperationNodeGets403AndTheTimeOfRetryAfterIsLongerThan3600Seconds() {
		answerInOrder("/objects", json(403, "{}").withHeader("Retry-After", "735192"), created());

		NodeResult result = execute(withRetry(createCI(Kind.OPERATION), 3, 5));

		assertFailedWithoutARepeat(NodeErrorCode.STATUS_CODE, result);
		assertEquals(1, requestsFor("/objects").size(), "the requests");
		assertTellsOfTooManyRequests(assertInstanceOf(NodeResult.FailedRequest.class, result));
	}

	@Test
	void sendTellsOfTooManyRequestsAndTheNumberOfTheTriesWhenTheAuthenticationStepIsRefusedInEachTry() {
		ResponseDefinitionBuilder refused = json(403, "{}").withHeader("Retry-After", "1800");
		answerInOrder("/login", refused, refused);

		NodeResult result = execute(withRetry(createCI(aConnector()), 2, 5));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals("login", failed.step()), () -> assertEquals(403, failed.statusCode()),
				() -> assertEquals(1, failed.repeats()), () -> assertNamesTheNumberOfTries(2, failed),
				() -> assertTellsOfTooManyRequests(failed),
				() -> assertFalse(failed.message().contains("1800"), "the seconds in " + failed.message()));
	}

	/// The engine knows no connector for this kind of node, so the header makes no wait and no other message.
	@Test
	void sendRepeats403WithRetryAfterOnlyWhenTheNodeHasAConnector() {
		ResponseDefinitionBuilder refused = json(403, "{}").withHeader("Retry-After", "3");
		answerInOrder("/objects", refused, refused, created());

		NodeResult ofTheRequestNode = execute(withRetry(createCI(Kind.REQUEST), 2, 5));
		NodeResult ofTheOperationNode = execute(withRetry(createCI(Kind.OPERATION), 2, 5));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, ofTheRequestNode);
		assertEquals(0, failed.repeats());
		assertFalse(failed.message().contains("too many requests"), "the message " + failed.message());
		assertInstanceOf(NodeResult.Done.class, ofTheOperationNode);
		assertEquals(1, ofTheOperationNode.repeats());
	}

	/// Without a rule, 200 is a success, and 403 and 409 have no repeat.
	@ParameterizedTest(name = "{0}, the node names an operation: {1}")
	@CsvSource({ "200, true", "200, false", "403, true", "409, false" })
	void sendRepeatsTheRequestOfAnOperationNodeWhenARefusalRuleAppliesToTheResponse(int statusCode,
			boolean namesAnOperation) {
		answerInOrder("/objects", json(statusCode, "{ \"state\": \"THROTTLED\" }"), created());
		NodeConnectorFixture connector = aConnector().withRefusalRules(THROTTLED, new RefusalRule("403", "THROTTLED"),
				new RefusalRule("409", null));

		NodeResult result = execute(
				withRetry(createCI(namesAnOperation ? connector : connector.withoutOperation()), 2, 5));

		assertEquals(201, assertInstanceOf(NodeResult.Done.class, result).response().statusCode());
		assertEquals(1, result.repeats());
		assertEquals(List.of(LOGIN, CREATE, CREATE), requestsAtTheExternalSystem());
		assertEquals(seconds(5), wait.lengths());
	}

	@Test
	void sendGivesDoneWithoutASecondRequestWhenA200DoesNotHaveTheTextOfTheRefusalRule() {
		answerInOrder("/objects", json(200, "{ \"id\": 4711 }"), created());

		NodeResult result = execute(withRetry(createCI(aConnector().withRefusalRules(THROTTLED)), 3, 5));

		assertEquals("{ \"id\": 4711 }", assertInstanceOf(NodeResult.Done.class, result).response().body());
		assertEquals(0, result.repeats());
		assertEquals(List.of(LOGIN, CREATE), requestsAtTheExternalSystem());
	}

	@Test
	void sendSendsNoSecondRequestWhenA403DoesNotHaveTheTextOfTheRefusalRule() {
		answerInOrder("/objects", json(403, "{ \"error\": \"no permission\" }"), created());
		NodeConnectorFixture connector = aConnector().withRefusalRules(new RefusalRule("403", "rateLimitExceeded"));

		NodeResult result = execute(withRetry(createCI(connector), 3, 5));

		assertFailedWithoutARepeat(NodeErrorCode.STATUS_CODE, result);
		String message = assertInstanceOf(NodeResult.FailedRequest.class, result).message();
		assertFalse(message.contains("too many requests"), "the message " + message);
	}

	@ParameterizedTest
	@CsvSource({ "200, ERROR_CONDITION", "403, STATUS_CODE" })
	void sendTellsOfTooManyRequestsAndHidesTheTextOfTheRuleWhenTheRefusedNodeHasNoRetry(int statusCode,
			NodeErrorCode code) {
		String text = "Text-" + UUID.randomUUID();
		answerInOrder("/objects", json(statusCode, "{ \"state\": \"" + text + "\" }"), created());

		NodeResult result = execute(createCI(
				aConnector().withRefusalRules(new RefusalRule("200", text), new RefusalRule("403", text))));

		assertFailedWithoutARepeat(code, result);
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertEquals(statusCode, failed.statusCode());
		assertTrue(failed.message().contains(ALIAS), "the node in " + failed.message());
		assertTellsOfTooManyRequests(failed);
		assertFalse(failed.message().contains(text), "the text of the rule in " + failed.message());
		assertFalse(failed.toString().contains(text), "the text of the rule in " + failed);
	}

	@Test
	void sendSendsTheAuthenticationStepAgainWhenARefusalRuleFindsItsTextInA200() {
		answerInOrder("/login", json(200, "{ \"state\": \"THROTTLED\" }"), aToken());
		answerInOrder("/objects", created());

		NodeResult result = execute(withRetry(createCI(aConnector().withRefusalRules(THROTTLED)), 2, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(List.of(LOGIN, LOGIN, CREATE), requestsAtTheExternalSystem());
		assertEquals(seconds(5), wait.lengths());
	}

	@Test
	void sendTellsOfTooManyRequestsAndHidesTheTextOfTheRuleWhenTheAuthenticationStepIsRefusedByTheRule() {
		String text = "Text-" + UUID.randomUUID();
		answerInOrder("/login", json(200, "{ \"state\": \"" + text + "\" }"), aToken());

		NodeResult result = execute(createCI(aConnector().withRefusalRules(new RefusalRule("200", text))));

		assertFailedWithoutARepeat(NodeErrorCode.ERROR_CONDITION, result);
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals("login", failed.step()), () -> assertEquals(200, failed.statusCode()),
				() -> assertTellsOfTooManyRequests(failed),
				() -> assertFalse(failed.message().contains(text), "the text of the rule in " + failed.message()));
	}

	/// The turn starts the wait of the connector with the refusal.
	@ParameterizedTest
	@ValueSource(strings = { "/login", "/objects" })
	void sendGivesTheRefusalToTheTurnWhenARefusalRuleFindsItsTextInA200(String refusedPath) {
		answerInOrder("/objects", created());
		answerInOrder(refusedPath, json(200, "{ \"state\": \"THROTTLED\" }"));
		RunStop stop = new RunStop();
		FakeTurn turn = new FakeTurn(stop);

		NodeResult result = sendWithTurns(action, createCI(aConnector().withRefusalRules(THROTTLED)), values, secrets,
				stop, wait, turn);

		assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertEquals(List.of(new TooManyRequests(null)), turn.refusals());
	}

	private static void assertTellsOfTooManyRequests(NodeResult.FailedRequest failed) {
		assertTrue(failed.message().contains("too many requests"), "the cause in " + failed.message());
		assertFalse(failed.message().contains("735192"), "the seconds in " + failed.message());
	}

	private void assertFailedWithoutARepeat(NodeErrorCode code, NodeResult result) {
		assertEquals(code, assertInstanceOf(NodeResult.FailedRequest.class, result).code());
		assertEquals(0, result.repeats());
		assertEquals(List.of(), wait.lengths());
	}

	private static void assertNamesTheNumberOfTries(int tries, NodeResult.FailedRequest failed) {
		assertTrue(Pattern.compile("\\b" + tries + "\\b").matcher(failed.message()).find(),
				"the number of tries in " + failed.message());
	}

	private NodeResult execute(NodeInput node) {
		return sendWithRepeats(action, node, List.of(), values, kept, secrets, wait);
	}

	private NodeResult executeOnAnotherThread(NodeInput node) {
		return CompletableFuture
			.supplyAsync(() -> sendWithRepeats(action, node, List.of(), new FakeRunValues(), kept,
					FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()), new FakeWait(clock)))
			.orTimeout(5, TimeUnit.SECONDS)
			.join();
	}

	private static NodeInput createCI(Kind kind) {
		return switch (kind) {
			case OPERATION -> createCI(aConnector());
			case REQUEST -> node(ALIAS, "{ \"type\": \"request\", \"method\": \"POST\", \"url\": "
					+ jsonOf(systemUrl() + "/objects") + ", " + fieldsWithTheHeader("X-Team", "blue") + " }");
		};
	}

	private static NodeInput createCI(NodeConnectorFixture connector) {
		return node(ALIAS, operationOf("POST", "{url}/objects", fieldsWithTheHeader("Authorization", "{bearer}")),
				connector.build());
	}

	private static String fieldsWithTheHeader(String name, String value) {
		return """
				"request": {
				  "query": { "type": "server" },
				  "header": { "X-Request-Id": { "$oc_expr": "concat('ci-', %s)" }, "%s": "%s" },
				  "body": { "name": "srv-1" }
				}""".formatted(REQUEST_ID, name, value);
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl());
	}

	private static void answerInOrder(String path, ResponseDefinitionBuilder... responses) {
		String before = Scenario.STARTED;
		for (int i = 0; i < responses.length; i++) {
			String after = "after the response " + i;
			externalSystem.stubFor(any(urlPathEqualTo(path)).inScenario(path)
				.whenScenarioStateIs(before)
				.willSetStateTo(after)
				.willReturn(responses[i]));
			before = after;
		}
		externalSystem.stubFor(any(urlPathEqualTo(path)).inScenario(path)
			.whenScenarioStateIs(before)
			.willReturn(json(404, "{ \"error\": \"a request too many\" }")));
	}

	private static ResponseDefinitionBuilder aToken() {
		return json(200, "{ \"token\": \"Token-" + UUID.randomUUID() + "\" }");
	}

	private static ResponseDefinitionBuilder busy() {
		return json(503, "{ \"error\": \"busy\" }");
	}

	private static ResponseDefinitionBuilder limited(String retryAfter) {
		return json(429, "{ \"error\": \"too many requests\" }").withHeader("Retry-After", retryAfter);
	}

	private static ResponseDefinitionBuilder created() {
		return json(201, "{ \"id\": 4711 }");
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	private static List<Duration> seconds(long... lengths) {
		return LongStream.of(lengths).mapToObj(Duration::ofSeconds).toList();
	}

	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()))
			.stream()
			.map(request -> request.getMethod() + " " + request.getUrl())
			.toList();
	}

	private static List<LoggedRequest> requestsFor(String path) {
		return externalSystem.findAll(anyRequestedFor(urlPathEqualTo(path)));
	}

	private static String fullTextOf(LoggedRequest request) {
		return request.getMethod() + " " + request.getUrl() + "\n" + request.getHeaders() + "\n"
				+ request.getBodyAsString();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	private enum Kind {

		OPERATION, REQUEST

	}

}
