package io.opencelium.execution.node;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.assertDivided;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.divided;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withTimeLimit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.answerInOrder;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.json;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.numbers;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.splitOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.ticketsIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.upToBytes;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.withTickets;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Each request has 1 ticket. The first request has the number 0 in an error.
@Timeout(60)
class NodeSplitFailureTest {

	private static final String LOGIN = "/login";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final FakeWait wait = new FakeWait(clock);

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

	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendSendsTheThirdRequestWhenTheSecondOneFailsAndTheSplitContinues(String type) {
		answerInOrder(externalSystem, 200, 404, 200);

		NodeResult result = send(withSplit(aNode(type), inPartsOf(1, OnError.CONTINUE)), withTickets(3));

		assertDivided(3, 2, 1, List.of("request 1 STATUS_CODE 404"), result);
		assertEquals(List.of(numbers(1, 1), numbers(2, 2), numbers(3, 3)), ticketsIn(externalSystem));
	}

	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendSendsNoThirdRequestWhenTheSecondOneFailsAndTheSplitStops(String type) {
		answerInOrder(externalSystem, 200, 404, 200);

		NodeResult result = send(withSplit(aNode(type), inPartsOf(1, OnError.STOP)), withTickets(3));

		assertDivided(3, 1, 1, List.of("request 1 STATUS_CODE 404"), result);
		assertEquals(List.of(numbers(1, 1), numbers(2, 2)), ticketsIn(externalSystem));
	}

	@Test
	void sendGives1ErrorForEachRequestInTheirOrderWhenEachRequestFailsAndTheSplitContinues() {
		answerInOrder(externalSystem, 404, 500, 403);

		NodeResult result = send(withSplit(aNode("request"), inPartsOf(1, OnError.CONTINUE)), withTickets(3));

		assertDivided(3, 0, 3,
				List.of("request 0 STATUS_CODE 404", "request 1 STATUS_CODE 500", "request 2 STATUS_CODE 403"), result);
		assertAll(divided(result).errors()
			.stream()
			.map(error -> () -> assertAll(
					() -> assertEquals("/draft/nodes/createTickets_1", error.path()),
					() -> assertTrue(error.message()
						.startsWith("The request of the node createTickets_1 got the status code " + error.statusCode() + "."),
							error.message()))));
	}

	@Test
	void sendSendsTheNextRequestWhenARequestGetsNoAnswerInTimeAndTheSplitContinues() {
		answerInOrder(externalSystem, 200, 200);
		externalSystem.stubFor(post(TICKETS_PATH).atPriority(1)
			.withRequestBody(equalToJson("{ \"tickets\": [ 2 ] }"))
			.willReturn(json(200, "{}").withFixedDelay(3000)));

		NodeResult result = send(withTimeLimit(withSplit(aNode("request"), inPartsOf(1, OnError.CONTINUE)), 1),
				withTickets(3));

		assertDivided(3, 2, 1, List.of("request 1 TIMEOUT"), result);
		assertEquals(List.of(numbers(1, 1), numbers(2, 2), numbers(3, 3)), ticketsIn(externalSystem));
	}

	/// The next request would send the same credential again, and the external system can then lock the account.
	@ParameterizedTest(name = "split.onError {0}")
	@EnumSource(OnError.class)
	void sendSendsTheLogin1TimeAndNoRequestWhenAnAuthenticationStepFails(OnError onError) {
		answerInOrder(externalSystem, 200, 200, 200);
		externalSystem.stubFor(post(LOGIN).atPriority(1).willReturn(json(403, "{}")));

		NodeResult result = send(withSplit(aNode("operation"), inPartsOf(1, onError)), withTickets(3));

		assertDivided(3, 0, 1, List.of("request 0 STATUS_CODE 403 login"), result);
		assertEquals(List.of(), ticketsIn(externalSystem));
		externalSystem.verify(1, postRequestedFor(urlPathEqualTo(LOGIN)));
	}

	/// A request node has no login that the engine can repeat.
	@Test
	void sendSendsNoNextRequestWhenARequestNodeGets401AndTheSplitContinues() {
		answerInOrder(externalSystem, 200, 401, 200);

		NodeResult result = send(withSplit(aNode("request"), inPartsOf(1, OnError.CONTINUE)), withTickets(3));

		assertDivided(3, 1, 1, List.of("request 1 STATUS_CODE 401"), result);
		assertEquals(List.of(numbers(1, 1), numbers(2, 2)), ticketsIn(externalSystem));
	}

	@Test
	void sendSendsNoNextRequestWhenARequestGets401AlsoAfterANewLoginAndTheSplitContinues() {
		answerInOrder(externalSystem, 200, 401, 401, 200);

		NodeResult result = send(withSplit(aNode("operation"), inPartsOf(1, OnError.CONTINUE)), withTickets(3));

		assertDivided(3, 1, 1, List.of("request 1 STATUS_CODE 401"), result);
		assertEquals(List.of(numbers(1, 1), numbers(2, 2), numbers(2, 2)), ticketsIn(externalSystem));
		externalSystem.verify(2, postRequestedFor(urlPathEqualTo(LOGIN)));
	}

	/// The 2 tries of ticket 1 and the first try of ticket 3 get 503.
	@Test
	void sendGivesEachRequestItsOwnTriesWhenARequestFailsAfterItsLastTryAndTheSplitContinues() {
		answerInOrder(externalSystem, 503, 503, 200, 503, 200);

		NodeResult result = send(withRetry(withSplit(aNode("request"), inPartsOf(1, OnError.CONTINUE)), 2, 5),
				withTickets(3));

		assertDivided(3, 2, 1, List.of("request 0 STATUS_CODE 503"), result);
		assertEquals(List.of(numbers(1, 1), numbers(1, 1), numbers(2, 2), numbers(3, 3), numbers(3, 3)),
				ticketsIn(externalSystem));
		assertEquals(2, result.repeats());
		assertEquals(List.of(Duration.ofSeconds(5), Duration.ofSeconds(5)), wait.lengths());
		String message = divided(result).errors().getFirst().message();
		assertTrue(message.endsWith(" The request had 2 tries."), message);
	}

	@Test
	void sendGivesTheFirst100ErrorsAndTheNumberOfAllFailedRequestsWhen101RequestsFail() {
		answerInOrder(externalSystem,
				IntStream.concat(IntStream.generate(() -> 404).limit(101), IntStream.of(200)).toArray());

		NodeResult result = send(withSplit(aNode("request"), inPartsOf(1, OnError.CONTINUE)), withTickets(102));

		assertDivided(102, 1, 101,
				IntStream.range(0, 100).mapToObj(request -> "request " + request + " STATUS_CODE 404").toList(), result);
		assertEquals(numbers(1, 102).stream().map(List::of).toList(), ticketsIn(externalSystem));
	}

	@ParameterizedTest(name = "{0} tickets and whenEmpty {1}")
	@CsvSource({ "3, SKIP, 3", "1, SKIP, 1", "0, SEND, 1" })
	void sendCountsEachRequestAsDoneWhenNoRequestFails(int tickets, WhenEmpty whenEmpty, int requests) {
		answerInOrder(externalSystem, 200, 200, 200);

		NodeResult result = send(withSplit(aNode("request"), splitOf("$.tickets", 1, whenEmpty)), withTickets(tickets));

		assertDivided(requests, requests, 0, List.of(), result);
		assertEquals(requests, ticketsIn(externalSystem).size(), "the requests");
	}

	/// The first ticket is too large, so no request goes out before the second one. Its header is incorrect only with the
	/// value that it gets at the send.
	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendGivesAnIncorrectNodeWhenTheFirstRequestThatCanGoOutIsIncorrect(String type) {
		answerInOrder(externalSystem, 200);
		FakeRunValues values = new FakeRunValues().withValue(TICKETS, List.of("x".repeat(1000), "a"))
			.withSecret("{#global.team}", "blue\r\n");

		NodeResult result = send(withSplit(aNodeWithAnIncorrectHeader(type), upToBytes(1000, null, OnError.CONTINUE)),
				values);

		assertOnlyError("/draft/nodes/createTickets_1/request/header/X-Team", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(List.of(), ticketsIn(externalSystem));
	}

	/// The message can name a value of a filter, and a log line can show the text of a record.
	@Test
	void toStringShowsNoMessageWhenTheResultHasAnError() {
		FailedPart error = new FailedPart("/draft/nodes/createTickets_1", 1, null, null, 200,
				NodeErrorCode.ERROR_CONDITION, "An error condition applies at $.errors[?(@.key == '" + HIDDEN + "')].");
		NodeResult.Divided result = new NodeResult.Divided(new RequestCounts(3, 2, 1), List.of(error), 0);

		assertFalse(error.toString().contains(HIDDEN), "the message in " + error);
		assertFalse(result.toString().contains(HIDDEN), "the message in " + result);
	}

	private NodeResult send(NodeInput node, FakeRunValues values) {
		return sendWithRepeats(action, node, List.of(), values, new RunKeptValues(clock),
				FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()), wait);
	}

	private static NodeInput aNodeWithAnIncorrectHeader(String type) {
		String request = """
				"request": { "header": { "X-Team": "%s" }, "body": { "tickets": "%s" } }""";
		if (type.equals("operation")) {
			return node("createTickets_1",
					operationOf("POST", "{url}" + TICKETS_PATH, request.formatted("{team}", TICKETS)),
					NodeConnectorFixture.aConnector(systemUrl()).withPublicItem("team", "blue\r\n").build());
		}
		return withSecretVariable(node("createTickets_1", """
				{ "type": "request", "method": "POST", "url": "%s", %s }""".formatted(systemUrl() + TICKETS_PATH,
				request.formatted("{#global.team}", TICKETS))), "team", systemUrl());
	}

	/// An `operation` node needs the authentication step `login`.
	private static NodeInput aNode(String type) {
		return type.equals("operation")
				? node("createTickets_1", operationOf("POST", "{url}" + TICKETS_PATH, """
						"request": { "header": { "Authorization": "{bearer}" }, "body": { "tickets": "%s" } }"""
					.formatted(TICKETS)), NodeConnectorFixture.aConnector(systemUrl()).build())
				: node("createTickets_1", """
						{ "type": "request", "method": "POST", "url": "%s", "request": { "body": { "tickets": "%s" } } }"""
					.formatted(systemUrl() + TICKETS_PATH, TICKETS));
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
