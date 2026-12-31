package io.opencelium.execution.node;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.listsInEachOther;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.answerInOrder;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.bodiesIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.json;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.numbers;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.ticketsIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.withTickets;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// Only the external system knows what went out, so each test reads the parts of the list in the requests that it got.
@Timeout(60)
class NodeSplitTest {

	private static final String BODY_PATH = "/draft/nodes/createTickets_1/request/body";

	private static final String BODY = """
			{ "source": "nightly", "team": { "id": 7, "room": null }, "tickets": "%s" }""".formatted(TICKETS);

	private static final String FORMAT = "{#global.format}";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static final OpenRequests OPEN_REQUESTS = new OpenRequests();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final FakeWait wait = new FakeWait(clock);

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(
				options().bindAddress("127.0.0.1").dynamicPort().extensions(OPEN_REQUESTS));
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswerEachOne() {
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(json(200, "{ \"token\": \"t-1\" }")));
		OPEN_REQUESTS.forget();
	}

	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendSendsTheElementsInTheirOrderIn3RequestsWhen250ElementsHaveTheLimit100(String type) {
		NodeResult result = send(withSplit(aNode(type, BODY), inPartsOf(100)), withTickets(250));

		assertNoFailure(result);
		assertEquals(List.of(numbers(1, 100), numbers(101, 200), numbers(201, 250)), ticketsIn(externalSystem));
		assertEquals(Collections.nCopies(3, valueOf("{ \"source\": \"nightly\", \"team\": { \"id\": 7, \"room\": null } }")),
				bodiesWithoutTheTickets());
	}

	/// The external system answers only when no second request comes for some time, so 2 open requests would meet there.
	@Test
	void sendHasNever2OpenRequestsWhenItSends3Requests() {
		OPEN_REQUESTS.holdEachOne();

		send(withSplit(aNode("request", BODY), inPartsOf(100)), withTickets(250));

		assertEquals(3, ticketsIn(externalSystem).size(), "the requests");
		assertEquals(1, OPEN_REQUESTS.mostTogether(), "the most open requests together");
	}

	@ParameterizedTest(name = "{0} elements with the limit {1}")
	@CsvSource({ "200, 100, 100 100", "101, 100, 100 1", "3, 1, 1 1 1", "7, 3, 3 3 1" })
	void sendFillsEachRequestToTheLimitWhenTheListHasMoreElements(int elements, int maxItems, String expected) {
		NodeResult result = send(withSplit(aNode("request", BODY), inPartsOf(maxItems)), withTickets(elements));

		assertNoFailure(result);
		assertEquals(expected, sizesOfTheParts());
	}

	@Test
	void sendSendsTheFullListIn1RequestOnlyWhenItHasNoMoreElementsThanTheLimitOrNoLimit() {
		NodeInput node = aNode("request", BODY);

		send(withSplit(node, inPartsOf(250)), withTickets(250));
		send(withSplit(node, inPartsOf(null)), withTickets(250));
		send(withSplit(node, inPartsOf(249)), withTickets(250));

		assertEquals("250 250 249 1", sizesOfTheParts());
	}

	/// `LIST` is the reference in the node, and the part of the list in a request.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			$                     | LIST
			$.data.tickets        | { "data": { "tickets": LIST, "team": "blue" }, "tickets": [ 7, 8, 9 ] }
			$.tickets[1].notes    | { "tickets": [ { "notes": [ 7, 8, 9 ] }, { "id": 5, "notes": LIST } ] }
			$.tickets[-1].notes   | { "tickets": [ { "notes": [ 7, 8, 9 ] }, { "id": 5, "notes": LIST } ] }
			$['all.tickets']      | { "all.tickets": LIST, "all": { "tickets": [ 7, 8, 9 ] } }
			$.tickets             | { "tickets": LIST, "numbers": [ 1, 2, 3 ] }
			""")
	void sendDividesOnlyTheListAtThePlaceWhenTheBodyHasOtherLists(String list, String body) {
		NodeInput node = aNode("request", body.replace("LIST", "\"" + TICKETS + "\""));

		NodeResult result = send(withSplit(node, new NodeSplit(list, 2, WhenEmpty.SKIP)), withTickets(3));

		assertNoFailure(result);
		assertEquals(List.of(valueOf(body.replace("LIST", "[ 1, 2 ]")), valueOf(body.replace("LIST", "[ 3 ]"))),
				bodiesIn(externalSystem));
	}

	@Test
	void sendGivesTheFullListToAnotherFieldWhenItHasTheSameReference() {
		NodeInput node = aNode("request", """
				{ "tickets": "%1$s", "all": "%1$s", "number": { "$oc_expr": "length(%1$s)" } }""".formatted(TICKETS));

		send(withSplit(node, inPartsOf(2)), withTickets(3));

		assertEquals(List.of(valueOf("{ \"tickets\": [ 1, 2 ], \"all\": [ 1, 2, 3 ], \"number\": 3 }"),
				valueOf("{ \"tickets\": [ 3 ], \"all\": [ 1, 2, 3 ], \"number\": 3 }")), bodiesIn(externalSystem));
	}

	@Test
	void sendDividesTheResultWhenAnExpressionGivesTheList() {
		NodeInput node = aNode("request", """
				{ "tickets": { "$oc_expr": "%s" } }""".formatted(TICKETS));

		NodeResult result = send(withSplit(node, inPartsOf(2)), withTickets(3));

		assertNoFailure(result);
		assertEquals(List.of(numbers(1, 2), numbers(3, 3)), ticketsIn(externalSystem));
	}

	/// The engine calculates each value before the first request, so a script does not run again for each request.
	@Test
	void sendDividesTheResultAndRunsTheScript1TimeWhenAScriptGivesTheList() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("[ 1, 2, 3 ]");
		NodeInput node = withSplit(aNode("request", "{ \"tickets\": " + scriptOf("return tickets;") + " }"),
				inPartsOf(1));

		NodeResult result = sendWithScripts(node, engine);

		assertNoFailure(result);
		assertEquals(List.of(numbers(1, 1), numbers(2, 2), numbers(3, 3)), ticketsIn(externalSystem));
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	/// The node needs a login, and an empty list must also not cause this request.
	@ParameterizedTest(name = "{0}")
	@MethodSource("emptyLists")
	void sendSendsNoRequestUntilWhenEmptyIsSendWhenTheListIsEmpty(String description, FakeRunValues values) {
		NodeInput node = aNode("operation", BODY.replace(TICKETS, "{#getTickets_1.rs.body.$.tickets?}"));

		NodeResult skipped = send(withSplit(node, inPartsOf(100)), values);

		assertNoFailure(skipped);
		assertEquals(List.of(), requestsAtTheExternalSystem());

		NodeResult sent = send(withSplit(node, new NodeSplit("$.tickets", 100, WhenEmpty.SEND)), values);

		assertNoFailure(sent);
		assertEquals(
				List.of(valueOf("{ \"source\": \"nightly\", \"team\": { \"id\": 7, \"room\": null }, \"tickets\": [] }")),
				bodiesIn(externalSystem));
	}

	static Stream<Arguments> emptyLists() {
		String optional = "{#getTickets_1.rs.body.$.tickets?}";
		return Stream.of(arguments("an empty list", new FakeRunValues().withValue(optional, List.of())),
				arguments("null", new FakeRunValues().withValue(optional, null)),
				arguments("a missing value", new FakeRunValues().withMissing(optional, MissingReason.NO_PLACE)));
	}

	@ParameterizedTest(name = "{2} at {0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			$.tickets | /tickets | { "id": "hidden4711" }
			$.tickets | /tickets | "hidden4711"
			$.tickets | /tickets | ""
			$.tickets | /tickets | 4711
			$.tickets | /tickets | true
			$         | ``       | { "id": "hidden4711" }
			""")
	void sendGivesWrongTypeAtTheFieldAndSendsNothingWhenTheValueIsNoList(String list, String field, String value) {
		NodeInput node = aNode("request", list.equals("$") ? "\"" + TICKETS + "\"" : BODY);

		NodeResult result = send(withSplit(node, new NodeSplit(list, 100, WhenEmpty.SEND)),
				new FakeRunValues().withValue(TICKETS, valueOf(value)));

		assertOnlyError(BODY_PATH + field, NodeErrorCode.WRONG_TYPE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/// The run finds this before its first request, so no earlier node sends one.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"hidden4711\"", "4711", "true", "{ \"id\": \"hidden4711\" }" })
	void prepareGivesWrongTypeAtTheFieldWhenALiteralIsAtTheList(String literal) {
		NodeInput node = withSplit(aNode("request", "{ \"tickets\": " + literal + " }"), inPartsOf(100));

		assertOnlyError(BODY_PATH + "/tickets", NodeErrorCode.WRONG_TYPE, action.prepare(node));
	}

	@Test
	void prepareGivesWrongTypeAtTheFieldWhenThePlaceholderOfAnItemIsAtTheList() {
		NodeInput node = withSplit(aNode("operation", "{ \"tickets\": \"{url}\" }"), inPartsOf(100));

		assertOnlyError(BODY_PATH + "/tickets", NodeErrorCode.WRONG_TYPE, action.prepare(node));
	}

	@Test
	void sendSendsNoRequestWhenALiteralNullIsAtTheList() {
		NodeResult result = send(withSplit(aNode("request", "{ \"tickets\": null }"), inPartsOf(100)),
				new FakeRunValues());

		assertNoFailure(result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/// A save accepts these nodes, because it does not know the items of a connector.
	@ParameterizedTest(name = "contentType {0} and the header {1}")
	@CsvSource(nullValues = "none", value = { "text/plain; charset={cs}, none", "{format}, text/plain",
			"none, text/plain; charset={cs}" })
	void prepareGivesSplitBodyFormatWhenTheMediaTypeHasThePlaceholderOfAnUnknownItem(String contentType, String header) {
		String fields = (contentType == null ? "" : "\"contentType\": \"" + contentType + "\", ") + "\"request\": { "
				+ (header == null ? "" : "\"header\": { \"Content-Type\": \"" + header + "\" }, ") + "\"body\": " + BODY
				+ " }";
		NodeInput node = node("createTickets_1", operationOf("POST", "{url}" + TICKETS_PATH, fields),
				NodeConnectorFixture.aConnector(systemUrl()).build());

		assertOnlyError("/draft/nodes/createTickets_1/split/list", NodeErrorCode.SPLIT_BODY_FORMAT,
				action.prepare(withSplit(node, inPartsOf(2))));
	}

	/// A check of each part directly before its request would find the error only after 2 requests.
	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendSendsNothingOnlyWhenTheLastElementHasTooManyLevels(String type) {
		NodeInput node = withSplit(aNode(type, BODY), inPartsOf(1));

		NodeResult tooDeep = send(node, new FakeRunValues().withValue(TICKETS, List.of(1, 2, listsInEachOther(1101))));

		assertEquals(List.of(BODY_PATH + " INCORRECT_VALUE"), placesOf(tooDeep));
		assertEquals(List.of(), requestsAtTheExternalSystem());

		NodeResult correct = send(node, new FakeRunValues().withValue(TICKETS, List.of(1, 2, listsInEachOther(2))));

		assertNoFailure(correct);
		assertEquals(List.of(List.of(1), List.of(2), List.of(listsInEachOther(2))), ticketsIn(externalSystem));
	}

	/// A form can hold a list too, but it has no JSON value that a part of the list could replace.
	@Test
	void sendDividesTheListOnlyForJsonWhenTheRunGivesTheFormatOfTheBody() {
		NodeInput node = withSplit(
				node("createTickets_1",
						"""
								{ "type": "request", "method": "POST", "url": "%s", "contentType": "%s",
								  "request": { "body": { "tickets": "%s" } } }"""
							.formatted(systemUrl() + TICKETS_PATH, FORMAT, TICKETS)),
				inPartsOf(2));

		NodeResult ofAForm = send(node, withTickets(3).withValue(FORMAT, "application/x-www-form-urlencoded"));

		assertEquals(List.of("/draft/nodes/createTickets_1/split/list SPLIT_BODY_FORMAT"), placesOf(ofAForm));
		assertEquals(List.of(), requestsAtTheExternalSystem());

		NodeResult ofJson = send(node, withTickets(3).withValue(FORMAT, "application/json"));

		assertNoFailure(ofJson);
		assertEquals(List.of(numbers(1, 2), numbers(3, 3)), ticketsIn(externalSystem));
	}

	@Test
	void sendGivesEachRequestItsOwnTriesAndTheFirstWaitWhen2RequestsGet503() {
		answerInOrder(externalSystem, 503, 200, 503, 200, 200);

		NodeResult result = send(withRetry(withSplit(aNode("request", BODY), inPartsOf(1)), 2, 5), withTickets(3));

		assertNoFailure(result);
		assertEquals(List.of(numbers(1, 1), numbers(1, 1), numbers(2, 2), numbers(2, 2), numbers(3, 3)),
				ticketsIn(externalSystem));
		assertEquals(2, result.repeats());
		assertEquals(List.of(Duration.ofSeconds(5), Duration.ofSeconds(5)), wait.lengths());
	}

	@Test
	void sendGivesTheFailedRequestAndSendsNoNextOneWhenARequestFails() {
		answerInOrder(externalSystem, 200, 404, 200);

		NodeResult result = send(withSplit(aNode("request", BODY), inPartsOf(1)), withTickets(3));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(404, failed.statusCode()));
		assertEquals(List.of(numbers(1, 1), numbers(2, 2)), ticketsIn(externalSystem));
	}

	@Test
	void sendSendsEachPartWhenTheNodeHasMorePartsThanTheLimitOfThePages() {
		NodeInput node = node("createTickets_1", operationWith(BODY), RunFixture.DEFAULT_LIMITS, 2,
				NodeConnectorFixture.aConnector(systemUrl()).build());

		NodeResult result = send(withSplit(node, inPartsOf(1)), withTickets(3));

		assertNoFailure(result);
		assertEquals(List.of(numbers(1, 1), numbers(2, 2), numbers(3, 3)), ticketsIn(externalSystem));
	}

	/// The 3 responses have more than the limit only together.
	@Test
	void sendGivesNoFailureWhenOnlyTheResponsesTogetherAreAboveTheLimitOfTheResponseSize() {
		externalSystem.stubFor(any(anyUrl()).willReturn(json(200, "\"" + "x".repeat(600_000) + "\"")));
		NodeInput node = node("createTickets_1", requestWith(BODY), new PathLimits(1, 5, 1000));

		NodeResult result = send(withSplit(node, inPartsOf(1)), withTickets(3));

		assertNoFailure(result);
		assertEquals(List.of(numbers(1, 1), numbers(2, 2), numbers(3, 3)), ticketsIn(externalSystem));
	}

	private NodeResult send(NodeInput node, RunValues values) {
		return sendWithRepeats(action, node, List.of(), values, new RunKeptValues(clock),
				FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()), wait);
	}

	private NodeResult sendWithScripts(NodeInput node, FakeRunScriptEngine engine) {
		return NodeFixture.send(action, preparedOperation(action, node), List.of(), new FakeRunValues(), engine, null,
				FakeNodeSecrets.none());
	}

	private static NodeInput aNode(String type, String body) {
		return type.equals("request") ? node("createTickets_1", requestWith(body))
				: node("createTickets_1", operationWith(body), NodeConnectorFixture.aConnector(systemUrl()).build());
	}

	/// The node needs the authentication step `login`.
	private static String operationWith(String body) {
		return operationOf("POST", "{url}" + TICKETS_PATH, """
				"request": { "header": { "Authorization": "{bearer}" }, "body": %s }""".formatted(body));
	}

	private static String requestWith(String body) {
		return """
				{ "type": "request", "method": "POST", "url": "%s", "request": { "body": %s } }"""
			.formatted(systemUrl() + TICKETS_PATH, body);
	}

	/// The result of a divided list can have a kind of its own, so this names the kinds that it must not have.
	private static void assertNoFailure(NodeResult result) {
		assertTrue(!(result instanceof IncorrectNode) && !(result instanceof NodeResult.FailedRequest)
				&& !(result instanceof NodeResult.Stopped), "a result without a failure, not " + result);
	}

	private static List<Object> bodiesWithoutTheTickets() {
		return bodiesIn(externalSystem).stream().<Object>map(body -> {
			Map<Object, Object> others = new LinkedHashMap<>((Map<?, ?>) body);
			others.remove("tickets");
			return others;
		}).toList();
	}

	private static String sizesOfTheParts() {
		return String.join(" ",
				ticketsIn(externalSystem).stream().map(part -> String.valueOf(((List<?>) part).size())).toList());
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

	private static final class OpenRequests implements ServeEventListener {

		private static final long LONGEST_WAIT_MILLISECONDS = 200;

		private final AtomicInteger open = new AtomicInteger();

		private final AtomicInteger most = new AtomicInteger();

		private final Semaphore arrivals = new Semaphore(0);

		private volatile boolean holds;

		void forget() {
			holds = false;
			open.set(0);
			most.set(0);
			arrivals.drainPermits();
		}

		/// Each request then stays open until a second one comes, or for some time.
		void holdEachOne() {
			holds = true;
		}

		int mostTogether() {
			return most.get();
		}

		@Override
		public void beforeMatch(ServeEvent serveEvent, Parameters parameters) {
			most.accumulateAndGet(open.incrementAndGet(), Math::max);
			arrivals.release();
		}

		@Override
		public void beforeResponseSent(ServeEvent serveEvent, Parameters parameters) {
			try {
				if (holds) {
					arrivals.tryAcquire(2, LONGEST_WAIT_MILLISECONDS, TimeUnit.MILLISECONDS);
				}
				arrivals.drainPermits();
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			}
			open.decrementAndGet();
		}

		@Override
		public String getName() {
			return "open-requests";
		}

	}

}
