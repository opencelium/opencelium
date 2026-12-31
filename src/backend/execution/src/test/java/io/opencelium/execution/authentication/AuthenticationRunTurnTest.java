package io.opencelium.execution.authentication;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Header;
import io.opencelium.execution.authentication.LastRequest.Answer;
import io.opencelium.execution.node.NodeConnector;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.StepItemValues;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeTurn;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.WatchedRequests;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fake.FakeTurn.REQUEST_ENDED;
import static io.opencelium.execution.testsupport.fake.FakeTurn.TAKE;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.login;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The request of a node needs the token of the step `login`. In some tests, `login` needs the session ID of the step
/// `session`. The external system gets only the steps, and the steps of a turn show the request itself as `private`.
@Timeout(60)
class AuthenticationRunTurnTest {

	private static final String SESSION = "POST /session";

	private static final String LOGIN = "POST /login";

	private static final String PRIVATE = "private";

	private static final int AN_HOUR = 3_600;

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static final WatchedRequests REQUESTS = new WatchedRequests();

	private static WireMockServer externalSystem;

	private final AuthenticationRun run = new AuthenticationRun(new RequestBuilder(),
			new RequestClient(EVALUATION_THREADS));

	private final MovedClock clock = new MovedClock(START);

	/// The nodes of the test are in 1 run.
	private final RunKeptValues kept = new RunKeptValues(clock);

	private final RunStop stop = new RunStop();

	private final FakeTurn turn = new FakeTurn(stop);

	private final String token = "Token-" + UUID.randomUUID();

	private final String session = "Session-" + UUID.randomUUID();

	private final FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password",
			"Password-" + UUID.randomUUID());

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().extensions(REQUESTS));
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void answerEachStep() {
		externalSystem.resetAll();
		externalSystem.stubFor(post("/session").willReturn(okJson("{ \"session\": \"" + session + "\" }")));
		externalSystem.stubFor(post("/login").willReturn(okJson("{ \"token\": \"" + token + "\" }")));
		REQUESTS.during(turn::add);
	}

	@Test
	void runTakesATurnForEachStepAndForTheRequestWhenTheRequestNeeds2Steps() {
		PrivateRequest request = new PrivateRequest(turn, Answer.OTHER);

		RunEnd<Integer> end = run(request, withASession(aConnector()), turn);

		assertEquals(new RunEnd.Last<>(1, true), end);
		assertEquals(List.of(token), request.tokens);
		assertEquals(List.of(TAKE, SESSION, REQUEST_ENDED, TAKE, LOGIN, REQUEST_ENDED, TAKE, PRIVATE, REQUEST_ENDED),
				turn.steps());
	}

	@Test
	void runTakesATurnForEachRequestOfTheRepeatWhenTheKeptTokenGets401() {
		NodeConnectorFixture connector = aConnector().withLifetime("token", AN_HOUR);
		run(new PrivateRequest(new FakeTurn(stop), Answer.OTHER), connector, new FakeTurn(stop));
		FakeTurn ofTheNextNode = new FakeTurn(stop);
		REQUESTS.during(ofTheNextNode::add);

		run(new PrivateRequest(ofTheNextNode, Answer.UNAUTHORIZED, Answer.OTHER), connector, ofTheNextNode);

		assertEquals(List.of(TAKE, PRIVATE, REQUEST_ENDED, TAKE, LOGIN, REQUEST_ENDED, TAKE, PRIVATE, REQUEST_ENDED),
				ofTheNextNode.steps());
	}

	/// The first node waits for the turn of its second step. A wait that keeps the other nodes of the run out would let the
	/// second node wait too.
	@Test
	void runSendsEachStep1TimeWhenAnotherNodeSendsTheSecondStepInTheWaitOfTheFirstNode() throws Exception {
		NodeConnectorFixture connector = withASession(aConnector()).withLifetime("sessionId", AN_HOUR)
			.withLifetime("token", AN_HOUR);
		StopPoint waitOfTheFirstNode = new StopPoint();
		turn.withAWait(2, waitOfTheFirstNode);
		FakeTurn ofTheSecondNode = new FakeTurn(stop);
		PrivateRequest first = new PrivateRequest(turn, Answer.OTHER);
		PrivateRequest second = new PrivateRequest(ofTheSecondNode, Answer.OTHER);
		REQUESTS.forget();
		RunningCall<RunEnd<Integer>> firstNode = RunningCall.start(() -> run(first, connector, turn));
		try {
			awaitTheThread(waitOfTheFirstNode, firstNode);

			RunningCall<RunEnd<Integer>> secondNode = RunningCall
				.start(() -> run(second, connector, ofTheSecondNode));

			assertEquals(new RunEnd.Last<>(1, true), secondNode.result());
			assertEquals(List.of(SESSION, LOGIN), requestsAtTheExternalSystem());
		}
		finally {
			waitOfTheFirstNode.letItGoOn();
		}
		assertInstanceOf(RunEnd.Last.class, firstNode.result());
		assertEquals(List.of(SESSION, LOGIN), requestsAtTheExternalSystem(), "the steps of the 2 nodes");
		assertEquals(List.of(token), first.tokens);
		assertEquals(List.of(token), second.tokens);
		assertEquals(List.of(TAKE, REQUEST_ENDED, TAKE, PRIVATE, REQUEST_ENDED), turn.steps(),
				"the first node uses the turn of its second step for its request");
	}

	@Test
	void runGives2StoppedNodesAndSendsNothingMoreWhenTheRunEndsInTheirWaits() throws Exception {
		NodeConnectorFixture connector = withASession(aConnector()).withLifetime("sessionId", AN_HOUR)
			.withLifetime("token", AN_HOUR);
		StopPoint waitOfTheFirstNode = new StopPoint();
		StopPoint waitOfTheSecondNode = new StopPoint();
		turn.withAWait(2, waitOfTheFirstNode);
		FakeTurn ofTheSecondNode = new FakeTurn(stop).withAWait(1, waitOfTheSecondNode);
		RunningCall<RunEnd<Integer>> firstNode = RunningCall
			.start(() -> run(new PrivateRequest(turn), connector, turn));
		awaitTheThread(waitOfTheFirstNode, firstNode);
		RunningCall<RunEnd<Integer>> secondNode = RunningCall
			.start(() -> run(new PrivateRequest(ofTheSecondNode), connector, ofTheSecondNode));
		awaitTheThread(waitOfTheSecondNode, secondNode);

		stop.set();
		waitOfTheFirstNode.letItGoOn();
		waitOfTheSecondNode.letItGoOn();

		assertEquals(new RunEnd.Stopped<>(), firstNode.result());
		assertEquals(new RunEnd.Stopped<>(), secondNode.result());
		assertEquals(List.of(SESSION), requestsAtTheExternalSystem());
	}

	/// The step of the first node can take many seconds. A request that counts from an earlier time gives its period too
	/// many requests.
	@Test
	void runAsksForItsTurnAgainWhenTheNodeWaitedForTheStepOfAnotherNode() throws Exception {
		NodeConnectorFixture connector = aConnector().withLifetime("token", AN_HOUR);
		StopPoint login = new StopPoint();
		REQUESTS.during(_ -> login.run());
		FakeTurn ofTheSecondNode = new FakeTurn(stop);
		RunningCall<RunEnd<Integer>> firstNode = RunningCall
			.start(() -> run(new PrivateRequest(turn, Answer.OTHER), connector, turn));
		RunningCall<RunEnd<Integer>> secondNode;
		int looksBefore;
		try {
			awaitTheThread(login, firstNode);
			secondNode = RunningCall
				.start(() -> run(new PrivateRequest(ofTheSecondNode, Answer.OTHER), connector, ofTheSecondNode))
				.untilItWaits();
			looksBefore = ofTheSecondNode.looks();
		}
		finally {
			login.letItGoOn();
		}

		firstNode.result();
		secondNode.result();
		assertEquals(List.of(LOGIN), requestsAtTheExternalSystem());
		assertTrue(ofTheSecondNode.looks() > looksBefore, "the node asks for its turn after the step of the other node");
	}

	/// New steps need turns too, so a node could wait and send them again without an end.
	@Test
	void runSendsTheRequestWithTheTokenWhenItsLifetimeEndsInTheWaitForTheTurn() {
		turn.withAWait(2, () -> clock.moveTo(START.plusSeconds(61)));
		PrivateRequest request = new PrivateRequest(turn, Answer.OTHER);

		RunEnd<Integer> end = run(request, aConnector().withLifetime("token", 60), turn);

		assertEquals(new RunEnd.Last<>(1, true), end);
		assertEquals(List.of(token), request.tokens);
		assertEquals(List.of(TAKE, LOGIN, REQUEST_ENDED, TAKE, PRIVATE, REQUEST_ENDED), turn.steps());
	}

	@Test
	void runSendsTheSecondStepWithTheValueOfTheFirstOneWhenItsLifetimeEndsInTheWaitBetweenThem() {
		turn.withAWait(2, () -> clock.moveTo(START.plusSeconds(61)));

		run(new PrivateRequest(turn, Answer.OTHER), withASession(aConnector()).withLifetime("sessionId", 60), turn);

		assertEquals(List.of(TAKE, SESSION, REQUEST_ENDED, TAKE, LOGIN, REQUEST_ENDED, TAKE, PRIVATE, REQUEST_ENDED),
				turn.steps());
		externalSystem.verify(1, postRequestedFor(urlEqualTo("/login")).withHeader("X-Session", equalTo(session)));
	}

	/// The token is older than the wait of 61 seconds before each request, so 401 can come from its age.
	@ParameterizedTest(name = "a lifetime of {0} seconds")
	@ValueSource(ints = { 60, 3_600 })
	void runSendsTheStepAndTheRequestAgainOnly1TimeWhenTheRequestGets401AfterEachWait(int lifetimeSeconds) {
		turn.withAWait(2, () -> clock.moveTo(clock.instant().plusSeconds(61)));
		turn.withAWait(4, () -> clock.moveTo(clock.instant().plusSeconds(61)));
		PrivateRequest request = new PrivateRequest(turn, Answer.UNAUTHORIZED, Answer.UNAUTHORIZED);

		RunEnd<Integer> end = run(request, aConnector().withLifetime("token", lifetimeSeconds), turn);

		assertEquals(new RunEnd.Last<>(2, true), end);
		assertEquals(List.of(TAKE, LOGIN, REQUEST_ENDED, TAKE, PRIVATE, REQUEST_ENDED, TAKE, LOGIN, REQUEST_ENDED, TAKE,
				PRIVATE, REQUEST_ENDED), turn.steps());
	}

	@Test
	void runSendsNoRequestAgainWhenTheRequestGets401WithoutAWaitAfterItsStep() {
		PrivateRequest request = new PrivateRequest(turn, Answer.UNAUTHORIZED);

		RunEnd<Integer> end = run(request, aConnector().withLifetime("token", AN_HOUR), turn);

		assertEquals(new RunEnd.Last<>(1, true), end);
		assertEquals(List.of(TAKE, LOGIN, REQUEST_ENDED, TAKE, PRIVATE, REQUEST_ENDED), turn.steps());
	}

	/// Fails at once when the node ends before it comes to the point.
	private static void awaitTheThread(StopPoint point, RunningCall<RunEnd<Integer>> node) throws Exception {
		while (!point.isReached()) {
			if (node.hasEnded()) {
				throw new AssertionError("The node ended before its wait: " + node.result());
			}
			Thread.onSpinWait();
		}
	}

	private RunEnd<Integer> run(PrivateRequest request, NodeConnectorFixture fixture, FakeTurn turn) {
		NodeConnector connector = fixture.build();
		return run.run(request,
				new ConnectorParts(connector.shared(), secrets::protectedValues, connector.limits(), secrets::proxy),
				kept.forExecution(Duration.ofSeconds(10)), new PageStepValues(), stop, turn);
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl()).withSteps(login("{url}/login"));
	}

	private static NodeConnectorFixture withASession(NodeConnectorFixture connector) {
		return connector.withPrivateItem("sessionId", "{#session.body.$.session}")
			.withSteps(step("session", "{url}/session"),
					step("login", "{url}/login", new Header("X-Session", null, "{sessionId}")));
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

	/// Gives its own number, from 1, with the next answer.
	private static final class PrivateRequest implements LastRequest<Integer> {

		private final FakeTurn turn;

		private final List<Answer> answers;

		private final List<String> tokens = new ArrayList<>();

		PrivateRequest(FakeTurn turn, Answer... answers) {
			this.turn = turn;
			this.answers = List.of(answers);
		}

		@Override
		public Set<String> itemNames() {
			return Set.of("token");
		}

		@Override
		public Optional<RequestAddress> address() {
			return RequestAddress.of(systemUrl(), List.of(), Map.of());
		}

		@Override
		public Result<Integer> send(StepItemValues stepValues) {
			turn.add(PRIVATE);
			tokens.add(stepValues.values().get("token"));
			return new Result<>(tokens.size(), answers.get(tokens.size() - 1));
		}

	}

}
