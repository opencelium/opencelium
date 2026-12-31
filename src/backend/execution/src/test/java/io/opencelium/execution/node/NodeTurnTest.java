package io.opencelium.execution.node;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeTurn;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.WatchedRequests;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fake.FakeTurn.REQUEST_ENDED;
import static io.opencelium.execution.testsupport.fake.FakeTurn.TAKE;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithTurns;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withTimeLimit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.withTickets;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The external system adds each request that it gets to the steps of the turn, before it sends its answer. So the steps
/// show if the request had a turn of its own.
@Timeout(60)
class NodeTurnTest {

	private static final String LOGIN = "POST /login";

	private static final String PRIVATE = "GET /private";

	private static final String WAIT = "wait before the next try";

	private static final Pagination BY_OFFSET = new Pagination("offset", "startAt", null, null, null, "body.$.items",
			"body.$.total", null);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static final WatchedRequests REQUESTS = new WatchedRequests();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final RunStop stop = new RunStop();

	private final FakeTurn turn = new FakeTurn(stop);

	private final FakeWait wait = new FakeWait(new MovedClock(Instant.parse("2030-01-02T02:00:00Z")));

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
	void answerEachRequest() {
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(json(200, "{}")));
		externalSystem.stubFor(
				post("/login").willReturn(json(200, "{ \"token\": \"Token-" + UUID.randomUUID() + "\" }")));
		externalSystem.stubFor(get("/items?startAt=0").willReturn(page(206, "1, 2")));
		externalSystem.stubFor(get("/items?startAt=2").willReturn(page(203, "3, 4")));
		externalSystem.stubFor(get("/items?startAt=4").willReturn(page(200, "5")));
		REQUESTS.during(turn::add);
		wait.during(() -> turn.add(WAIT));
	}

	@Test
	void sendTakesATurnForEachPageWhenTheListHas3Pages() {
		assertInstanceOf(NodeResult.Done.class, send(aList()));

		assertEquals(List.of(TAKE, "GET /items?startAt=0", REQUEST_ENDED, TAKE, "GET /items?startAt=2", REQUEST_ENDED,
				TAKE, "GET /items?startAt=4", REQUEST_ENDED), turn.steps());
	}

	/// A node that keeps its turn in the wait before its next try stops all other requests of the connector.
	@Test
	void sendTakesATurnForEachTryAndHasNoneBetweenThemWhenTheFirstTryGets503() {
		answerInOrder(503, 200);

		NodeResult result = send(withRetry(aNode("{}"), 2, 5));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(1, result.repeats());
		assertEquals(List.of(TAKE, PRIVATE, REQUEST_ENDED, WAIT, TAKE, PRIVATE, REQUEST_ENDED), turn.steps());
	}

	@Test
	void sendTakesATurnForTheAuthenticationStepAndForTheRequestWhenTheNodeNeedsALogin() {
		assertInstanceOf(NodeResult.Done.class, send(aNode("{ \"Authorization\": \"{bearer}\" }")));

		assertEquals(List.of(TAKE, LOGIN, REQUEST_ENDED, TAKE, PRIVATE, REQUEST_ENDED), turn.steps());
	}

	@Test
	void sendTakesATurnForEachRequestOfADividedListWhenTheListGoesOutIn3Parts() {
		assertInstanceOf(NodeResult.Divided.class, send(aDividedList(), withTickets(5)));

		assertEquals(List.of(TAKE, "POST /tickets", REQUEST_ENDED, TAKE, "POST /tickets", REQUEST_ENDED, TAKE,
				"POST /tickets", REQUEST_ENDED), turn.steps());
	}

	@Test
	void sendEndsTheRequestOfTheTurnWhenNoServerListens() {
		NodeResult result = send(node("getPrivate_1", operationOf("{url}/private"),
				NodeConnectorFixture.aConnector("http://127.0.0.1:1").build()));

		assertEquals(NodeErrorCode.NO_CONNECTION, assertInstanceOf(NodeResult.FailedRequest.class, result).code());
		assertEquals(List.of(TAKE, REQUEST_ENDED), turn.steps());
	}

	@Test
	void sendEndsTheRequestOfTheTurnWhenTheAnswerComesAfterTheTimeLimit() {
		StopPoint answer = new StopPoint();
		REQUESTS.during(request -> {
			turn.add(request);
			answer.run();
		});
		try {
			NodeResult result = send(withTimeLimit(aNode("{}"), 1));

			assertEquals(NodeErrorCode.TIMEOUT, assertInstanceOf(NodeResult.FailedRequest.class, result).code());
			assertEquals(List.of(TAKE, PRIVATE, REQUEST_ENDED), turn.steps());
		}
		finally {
			answer.letItGoOn();
		}
	}

	@Test
	void sendGivesStoppedWithTheStatusCodeOfTheLastPageWhenTheRunEndsInTheWaitBeforeTheNextPage() {
		turn.withAWait(2, stop::set);

		NodeResult result = send(aList());

		assertEquals(new NodeResult.Stopped(206), result);
		assertEquals(List.of(TAKE, "GET /items?startAt=0", REQUEST_ENDED), turn.steps());
	}

	@Test
	void sendGivesStoppedWithTheEndedRequestWhenTheRunEndsInTheWaitBeforeTheSecondPartOfADividedList() {
		turn.withAWait(2, stop::set);

		NodeResult result = send(aDividedList(), withTickets(5));

		assertEquals(new NodeResult.Stopped(null, 0, new RequestCounts(3, 1, 0)), result);
		assertEquals(List.of(TAKE, "POST /tickets", REQUEST_ENDED), turn.steps());
	}

	@Test
	void sendGivesTheErrorOfTheFailedTryWhenTheRunEndsInTheWaitForTheTurnOfTheNextTry() {
		answerInOrder(503, 200);
		turn.withAWait(2, stop::set);

		NodeResult result = send(withRetry(aNode("{}"), 2, 5));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertEquals(NodeErrorCode.STATUS_CODE, failed.code());
		assertEquals(503, failed.statusCode());
		assertTrue(stop.preventedATry(), "the stop prevented the next try");
		assertEquals(List.of(Duration.ofSeconds(5)), wait.lengths());
		assertEquals(List.of(TAKE, PRIVATE, REQUEST_ENDED, WAIT), turn.steps());
	}

	private NodeResult send(NodeInput node) {
		return send(node, new FakeRunValues());
	}

	private NodeResult send(NodeInput node, RunValues values) {
		return sendWithTurns(action, node, values,
				FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()), stop, wait, turn);
	}

	private static NodeInput aNode(String headerAsJson) {
		return node("getPrivate_1",
				operationOf("GET", "{url}/private", "\"request\": { \"header\": " + headerAsJson + " }"),
				aConnector().build());
	}

	private static NodeInput aList() {
		return node("getItems_1", operationOf("GET", "{url}/items", "\"request\": { \"query\": { \"startAt\": 0 } }"),
				aConnector().withPagination(BY_OFFSET).build());
	}

	private static NodeInput aDividedList() {
		return withSplit(
				node("createTickets_1",
						operationOf("POST", "{url}/tickets",
								"\"request\": { \"body\": { \"tickets\": \"" + TICKETS + "\" } }"),
						aConnector().build()),
				inPartsOf(2));
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl());
	}

	/// The status codes are the ones of the requests to `/private`.
	private static void answerInOrder(int first, int second) {
		externalSystem.stubFor(get("/private").inScenario("tries")
			.whenScenarioStateIs(Scenario.STARTED)
			.willSetStateTo("second")
			.willReturn(json(first, "{}")));
		externalSystem.stubFor(get("/private").inScenario("tries")
			.whenScenarioStateIs("second")
			.willReturn(json(second, "{}")));
	}

	private static ResponseDefinitionBuilder page(int statusCode, String elementsAsJson) {
		return json(statusCode, "{ \"items\": [ " + elementsAsJson + " ], \"total\": 5 }");
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
