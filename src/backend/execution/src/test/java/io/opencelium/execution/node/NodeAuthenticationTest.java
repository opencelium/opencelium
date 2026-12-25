package io.opencelium.execution.node;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.invoker.Header;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.send;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The nodes of 1 run share the values of the authentication steps of their connector, for the lifetime of the step item.
 * A node with a valid kept value sends no authentication step. When 2 nodes need the value at the same time, 1 of them
 * sends the step, and the other one waits for it, but not longer than the time limit of the connector.
 * <p>
 * The status code 401 for a kept value gives new authentication steps and 1 repeat. A second 401, the status code 403,
 * and a 401 for a value that the node got itself give a failed request. When 2 nodes get the status code 401 for the same
 * kept value, only 1 of them sends the step again.
 * <p>
 * The external system is a WireMock server on the loopback address. It accepts {@code GET /private} only with the tokens
 * of the test, and gives the status code 401 for each other token. The step {@code login} is the one of
 * {@link NodeConnectorFixture}. The test controls the clock of the lifetimes. It also stops a node directly before a
 * request, because the action asks for the proxy there.
 */
@Timeout(60)
class NodeAuthenticationTest {

	private static final Instant START = Instant.parse("2026-12-25T10:00:00Z");

	private static final String PRIVATE_BODY = "{ \"id\": 4711 }";

	private static final String REFUSED_BODY = "{ \"error\": \"the token has ended\" }";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final AtomicReference<Instant> now = new AtomicReference<>(START);

	/** The kept values of the connector in the run of the test. */
	private final RunKeptValues kept = new RunKeptValues(now::get);

	private final String token = "Token-" + UUID.randomUUID();

	private final String newToken = "New-" + UUID.randomUUID();

	private final String password = "Password-" + UUID.randomUUID();

	private final StopPoint stop = new StopPoint();

	private final StopPoint secondStop = new StopPoint();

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
	void forgetTheRequestsAndGiveAndAcceptTheToken() {
		externalSystem.resetAll();
		answerTheLogin(tokenResponse(token));
		acceptOnly(token);
	}

	@AfterEach
	void letEachNodeGoOn() {
		stop.letItGoOn();
		secondStop.letItGoOn();
	}

	@Test
	void sendUsesTheKeptTokenAndSendsNoLoginWhenAnotherNodeOfTheRunGotIt() {
		NodeResult first = execute("getPrivate_1", kept);
		answerTheLogin(tokenResponse(newToken));
		NodeResult second = execute("getPrivate_2", kept);

		assertDone(first);
		assertDone(second);
		assertEquals(List.of("POST /login", "GET /private", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + token, "Bearer " + token), tokensAtTheExternalSystem());
	}

	@Test
	void sendSendsTheLoginForEachNodeWhenTheStepItemHasNoLifetime() {
		NodeConnectorFixture withoutALifetime = NodeConnectorFixture.aConnector(systemUrl());
		acceptOnly(token, newToken);

		NodeResult first = execute("getPrivate_1", withoutALifetime, kept);
		answerTheLogin(tokenResponse(newToken));
		NodeResult second = execute("getPrivate_2", withoutALifetime, kept);

		assertDone(first);
		assertDone(second);
		assertEquals(List.of("POST /login", "GET /private", "POST /login", "GET /private"),
				requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + token, "Bearer " + newToken), tokensAtTheExternalSystem());
	}

	/** The lifetime is 3600 seconds from the login, and the clock moves only between the nodes. */
	@Test
	void sendSendsTheLoginAgainOnlyAfterTheLifetimeWhenTheNodesOfARunExecuteLater() {
		acceptOnly(token, newToken);
		assertDone(execute("getPrivate_1", kept));
		answerTheLogin(tokenResponse(newToken));
		externalSystem.resetRequests();

		now.set(START.plusSeconds(3599));
		assertDone(execute("getPrivate_2", kept));
		assertEquals(List.of("GET /private"), requestsAtTheExternalSystem());

		now.set(START.plusSeconds(3600));
		assertDone(execute("getPrivate_3", kept));
		assertEquals(List.of("GET /private", "POST /login", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + token, "Bearer " + newToken), tokensAtTheExternalSystem());
	}

	/** Each connector of a run and each run have their own kept values. */
	@Test
	void sendSendsTheLoginWhenOnlyAnotherConnectorOrAnotherRunHasTheToken() {
		acceptOnly(token, newToken);

		NodeResult first = execute("getPrivate_1", kept);
		answerTheLogin(tokenResponse(newToken));
		NodeResult second = execute("getPrivate_1", new RunKeptValues(now::get));

		assertDone(first);
		assertDone(second);
		assertEquals(List.of("Bearer " + token, "Bearer " + newToken), tokensAtTheExternalSystem());
	}

	/** The first node stops directly before its login, until the second node waits for the value. */
	@Test
	void sendSendsTheLogin1TimeWhen2NodesNeedTheTokenAtTheSameTime() throws Exception {
		RunningCall<NodeResult> first = nodeThatStopsAt(stop, "getPrivate_1");

		RunningCall<NodeResult> second = RunningCall.start(() -> execute("getPrivate_2", kept)).untilItWaits();
		stop.letItGoOn();

		assertDone(first.result());
		assertDone(second.result());
		assertEquals(List.of("POST /login", "GET /private", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + token, "Bearer " + token), tokensAtTheExternalSystem());
	}

	/** The external system refuses the first login with the status code 500, and it answers the second one. */
	@Test
	void sendSendsTheLoginOfTheWaitingNodeWhenTheLoginOfTheFirstNodeFails() throws Exception {
		externalSystem.stubFor(post("/login").inScenario("login")
			.whenScenarioStateIs(Scenario.STARTED)
			.willSetStateTo("after the first login")
			.willReturn(aResponse().withStatus(500)));
		RunningCall<NodeResult> first = nodeThatStopsAt(stop, "getPrivate_1");
		RunningCall<NodeResult> second = RunningCall.start(() -> execute("getPrivate_2", kept)).untilItWaits();

		stop.letItGoOn();

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, first.result());
		assertAll(() -> assertEquals("login", failed.step()), () -> assertEquals(500, failed.statusCode()),
				() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()));
		assertDone(second.result());
		assertEquals(List.of("POST /login", "POST /login", "GET /private"), requestsAtTheExternalSystem());
	}

	/** The connector has a time limit of 2 seconds. The first node stops before its login for longer than that. */
	@Test
	void sendSendsTheLoginItselfAfterTheTimeLimitOfTheConnectorWhenTheLoginOfAnotherNodeDoesNotEnd()
			throws Exception {
		NodeConnectorFixture connector = aConnector()
			.withLimits(new RequestLimits(Duration.ofSeconds(2), true, ResponseFixture.MB));
		RunningCall<NodeResult> first = nodeThatStopsAt(stop, "getPrivate_1", connector);

		long start = System.nanoTime();
		NodeResult second = execute("getPrivate_2", connector, kept);
		long duration = System.nanoTime() - start;

		assertDone(second);
		assertFalse(first.hasEnded(), "the first node ended before the second one");
		assertTrue(duration >= Duration.ofSeconds(2).toNanos(), "the second node waited only " + duration + " ns");
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
		stop.letItGoOn();
		assertDone(first.result());
	}

	@Test
	void sendSendsTheLoginAgainAndRepeatsTheRequest1TimeWhenTheKeptTokenGets401() {
		assertDone(execute("getPrivate_1", kept));
		answerTheLogin(tokenResponse(newToken));
		acceptOnly(newToken);
		externalSystem.resetRequests();

		assertDone(execute("getPrivate_2", kept));

		assertEquals(List.of("GET /private", "POST /login", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + token, "Bearer " + newToken), tokensAtTheExternalSystem());
	}

	@Test
	void sendUsesTheNewTokenAndSendsNoLoginWhenANodeBeforeGotItAfterA401() {
		assertDone(execute("getPrivate_1", kept));
		answerTheLogin(tokenResponse(newToken));
		acceptOnly(newToken);
		assertDone(execute("getPrivate_2", kept));
		externalSystem.resetRequests();

		assertDone(execute("getPrivate_3", kept));

		assertEquals(List.of("GET /private"), requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + newToken), tokensAtTheExternalSystem());
	}

	@Test
	void sendGivesStatusCodeWithTheResponseAndNoSecondRepeatWhenTheNewTokenGets401Too() {
		assertDone(execute("getPrivate_1", kept));
		answerTheLogin(tokenResponse(newToken));
		acceptOnly();
		externalSystem.resetRequests();

		NodeResult result = execute("getPrivate_2", kept);

		assertRefused(401, "getPrivate_2", result);
		assertEquals(List.of("GET /private", "POST /login", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + token, "Bearer " + newToken), tokensAtTheExternalSystem());
	}

	/** No node of the run has a kept token before, so new authentication steps cannot change the answer. */
	@Test
	void sendGivesStatusCodeAndNoRepeatWhenTheTokenOfTheLoginOfTheNodeItselfGets401() {
		acceptOnly();

		NodeResult result = execute("getPrivate_1", kept);

		assertRefused(401, "getPrivate_1", result);
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesStatusCodeAndNoRepeatWhenTheKeptTokenGets403() {
		assertDone(execute("getPrivate_1", kept));
		externalSystem.stubFor(get("/private").willReturn(json(403, REFUSED_BODY)));
		externalSystem.resetRequests();

		NodeResult result = execute("getPrivate_2", kept);

		assertRefused(403, "getPrivate_2", result);
		assertEquals(List.of("GET /private"), requestsAtTheExternalSystem());
	}

	/** Both nodes have the kept token before 1 of them sends its request. */
	@Test
	void sendSendsTheLoginAgain1TimeWhen2NodesGet401ForTheSameKeptTokenAtTheSameTime() throws Exception {
		assertDone(execute("getPrivate_1", kept));
		answerTheLogin(tokenResponse(newToken));
		acceptOnly(newToken);
		externalSystem.resetRequests();
		RunningCall<NodeResult> first = nodeThatStopsAt(stop, "getPrivate_2");
		RunningCall<NodeResult> second = nodeThatStopsAt(secondStop, "getPrivate_3");

		stop.letItGoOn();
		secondStop.letItGoOn();

		assertDone(first.result());
		assertDone(second.result());
		assertEquals(1, requestsAtTheExternalSystem().stream().filter("POST /login"::equals).count(), "the logins");
		assertEquals(List.of("Bearer " + newToken, "Bearer " + newToken, "Bearer " + token, "Bearer " + token),
				tokensAtTheExternalSystem().stream().sorted().toList());
	}

	/** The late node has the old token and stops before its request, until the other node has the new token. */
	@Test
	void sendUsesTheNewTokenOfAnotherNodeAndSendsNoLoginWhenIts401ComesAfterTheNewLogin() throws Exception {
		assertDone(execute("getPrivate_1", kept));
		answerTheLogin(tokenResponse(newToken));
		acceptOnly(newToken);
		RunningCall<NodeResult> late = nodeThatStopsAt(stop, "getPrivate_2");
		assertDone(execute("getPrivate_3", kept));
		externalSystem.resetRequests();

		stop.letItGoOn();

		assertDone(late.result());
		assertEquals(List.of("GET /private", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(List.of("Bearer " + token, "Bearer " + newToken), tokensAtTheExternalSystem());
	}

	/**
	 * The step {@code login} sends the session ID of the step {@code session}. After 61 seconds, only the session ID is
	 * valid, and the external system refuses it.
	 */
	@Test
	void sendSendsAllStepsAgainWhenAnAuthenticationStepGets401ForAKeptValue() {
		NodeConnectorFixture connector = NodeConnectorFixture.aConnector(systemUrl())
			.withPrivateItem("sessionId", "{#session.body.$.session}")
			.withSteps(step("session", "{url}/session"),
					step("login", "{url}/login", new Header("X-Session", null, "{sessionId}")))
			.withLifetime("sessionId", 3600)
			.withLifetime("token", 60);
		String session = "Session-" + UUID.randomUUID();
		String newSession = "New-" + UUID.randomUUID();
		answerTheSession(session);
		assertDone(execute("getPrivate_1", connector, kept));
		now.set(START.plusSeconds(61));
		answerTheSession(newSession);
		answerTheLogin(json(401, REFUSED_BODY));
		externalSystem
			.stubFor(post("/login").withHeader("X-Session", equalTo(newSession)).willReturn(tokenResponse(newToken)));
		acceptOnly(newToken);
		externalSystem.resetRequests();

		assertDone(execute("getPrivate_2", connector, kept));

		assertEquals(List.of("POST /login", "POST /session", "POST /login", "GET /private"),
				requestsAtTheExternalSystem());
		assertEquals(List.of(session, newSession), headersOf("/login", "X-Session"));
	}

	/**
	 * The item {@code room} has no value, and an empty text is no path parameter. No request of this node went out, so the
	 * node is incorrect. Nothing shows that the external system accepts a value whose request did not go out, so the kept
	 * token ends, and the next node sends the login again.
	 */
	@Test
	void sendGivesAnIncorrectNodeWithoutARequestAndEndsTheKeptTokenWhenAFieldIsIncorrect() {
		assertDone(execute("getPrivate_1", kept));
		externalSystem.resetRequests();
		PreparedNode prepared = preparedOperation(action,
				node("getPrivate_2", operationOf("GET", systemUrl() + "/private/:id", """
						"request": { "path": { "id": "{room}" }, "header": { "Authorization": "Bearer {token}" } }"""),
						aConnector().build()));

		NodeResult result = send(action, prepared, List.of(), kept, secrets());

		assertEquals(List.of("/draft/nodes/getPrivate_2/request/path/id INCORRECT_VALUE"),
				placesOf(assertInstanceOf(IncorrectNode.class, result)));
		assertEquals(List.of(), requestsAtTheExternalSystem());
		answerTheLogin(tokenResponse(newToken));
		acceptOnly(newToken);
		assertDone(execute("getPrivate_3", kept));
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
	}

	/** Without this exception, each node of the run sends its own login, and nothing shows the mistake of the caller. */
	@Test
	void sendThrowsIllegalArgumentExceptionAndSendsNoRequestWhenAnOperationNodeGetsNoKeptValues() {
		assertThrowsExactly(IllegalArgumentException.class, () -> execute("getPrivate_1", null));

		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** A {@code request} node has no connector, so it has no kept values and no authentication step. */
	@Test
	void sendSendsOnlyTheRequestWhenTheNodeIsARequestNode() {
		externalSystem.stubFor(get("/public").willReturn(json(200, PRIVATE_BODY)));
		PreparedNode prepared = preparedOperation(action, node("getPublic_1", getOf(systemUrl() + "/public")));

		assertDone(send(action, prepared, List.of(), null, FakeNodeSecrets.none()));

		assertEquals(List.of("GET /public"), requestsAtTheExternalSystem());
	}

	private NodeResult execute(String alias, RunKeptValues keptValues) {
		return execute(alias, aConnector(), keptValues);
	}

	private NodeResult execute(String alias, NodeConnectorFixture connector, RunKeptValues keptValues) {
		return execute(alias, connector, keptValues, secrets());
	}

	/** Executes the node {@code GET /private} 1 time, outside a LOOP. It sends the token in a header. */
	private NodeResult execute(String alias, NodeConnectorFixture connector, RunKeptValues keptValues,
			FakeNodeSecrets secrets) {
		PreparedNode prepared = preparedOperation(action,
				node(alias, operationOf("GET", systemUrl() + "/private", """
						"request": { "header": { "Authorization": "Bearer {token}" } }"""), connector.build()));
		return send(action, prepared, List.of(), keptValues, secrets);
	}

	/** Executes the node on its own thread, and returns when it stops directly before its first request. */
	private RunningCall<NodeResult> nodeThatStopsAt(StopPoint beforeTheRequest, String alias) {
		return nodeThatStopsAt(beforeTheRequest, alias, aConnector());
	}

	private RunningCall<NodeResult> nodeThatStopsAt(StopPoint beforeTheRequest, String alias,
			NodeConnectorFixture connector) {
		FakeNodeSecrets secrets = new FakeNodeSecrets(Map.of("password", password), () -> {
			beforeTheRequest.run();
			return Optional.empty();
		});
		RunningCall<NodeResult> node = RunningCall.start(() -> execute(alias, connector, kept, secrets));
		beforeTheRequest.awaitTheThread();
		return node;
	}

	private FakeNodeSecrets secrets() {
		return FakeNodeSecrets.withProtectedValue("password", password);
	}

	/** The connector of the fixture, whose step item {@code token} has a lifetime of 3600 seconds. */
	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl()).withLifetime("token", 3600);
	}

	private static void assertDone(NodeResult result) {
		assertEquals(PRIVATE_BODY, assertInstanceOf(NodeResult.Done.class, result).response().body());
	}

	/** The message is a fixed text, so it shows no token. */
	private static void assertRefused(int statusCode, String alias, NodeResult result) {
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(statusCode, failed.statusCode()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertEquals("The request of the node " + alias + " got the status code " + statusCode
						+ ". Examine the request in the workflow.", failed.message()),
				() -> assertEquals(statusCode, failed.response().statusCode()),
				() -> assertEquals(REFUSED_BODY, failed.response().body()));
	}

	private static void answerTheLogin(ResponseDefinitionBuilder response) {
		externalSystem.stubFor(post("/login").willReturn(response));
	}

	private static void answerTheSession(String session) {
		externalSystem.stubFor(post("/session").willReturn(json(200, "{ \"session\": \"" + session + "\" }")));
	}

	/** From now on, {@code GET /private} gives the status code 200 for these tokens and 401 for each other one. */
	private static void acceptOnly(String... tokens) {
		externalSystem.stubFor(get("/private").willReturn(json(401, REFUSED_BODY)));
		for (String accepted : tokens) {
			externalSystem.stubFor(get("/private").withHeader("Authorization", equalTo("Bearer " + accepted))
				.willReturn(json(200, PRIVATE_BODY)));
		}
	}

	private static ResponseDefinitionBuilder tokenResponse(String token) {
		return json(200, "{ \"token\": \"" + token + "\" }");
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	/** @return the method and the path of each request, in the order of arrival */
	private static List<String> requestsAtTheExternalSystem() {
		return requests().stream().map(request -> request.getMethod() + " " + request.getUrl()).toList();
	}

	/** @return the header {@code Authorization} of each {@code GET /private}, in the order of arrival */
	private static List<String> tokensAtTheExternalSystem() {
		return headersOf("/private", "Authorization");
	}

	private static List<String> headersOf(String path, String header) {
		return requests().stream()
			.filter(request -> request.getUrl().equals(path))
			.map(request -> request.getHeader(header))
			.toList();
	}

	private static List<LoggedRequest> requests() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()));
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
