package io.opencelium.execution.node;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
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

import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.assertDivided;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.divided;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.bodiesIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.json;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.ticketsIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.upToBytes;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The size is the one of the body that the external system gets. The body `{"tickets":[]}` has 14 bytes. With n tickets
/// of 100 letters, each in quotes and with a comma between 2 of them, the body has 13 + 103 * n bytes.
@Timeout(60)
class NodeSplitSizeTest {

	private static final String BODY = "{ \"tickets\": \"%s\" }".formatted(TICKETS);

	/// The other parts of a body then need more than 1000 bytes.
	private static final String PAD = "x".repeat(1000);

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

	@BeforeEach
	void forgetTheRequestsAndAnswerEachOne() {
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(json(200, "{ \"token\": \"t-1\" }")));
	}

	/// The first send has no limit, so it shows the size of the full body. 1 byte less must then leave 1 element out.
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodies")
	void sendDividesTheListOnlyWhenTheFullBodyHas1ByteMoreThanTheLimit(String description, String list, String body,
			String tickets) {
		NodeInput node = aNode("request", body.replace("LIST", "\"" + TICKETS + "\""));
		FakeRunValues values = new FakeRunValues().withValue(TICKETS, valueOf(tickets));
		send(withSplit(node, new NodeSplit(list, null, null, OnError.STOP, WhenEmpty.SKIP)), values);
		int size = sizesOfTheBodies().getFirst();

		send(withSplit(node, new NodeSplit(list, null, size, OnError.STOP, WhenEmpty.SKIP)), values);

		assertEquals(List.of(size, size), sizesOfTheBodies(), "the bodies without a limit and with their size as the limit");

		send(withSplit(node, new NodeSplit(list, null, size - 1, OnError.STOP, WhenEmpty.SKIP)), values);

		List<Integer> divided = sizesOfTheBodies().subList(2, sizesOfTheBodies().size());
		assertEquals(2, divided.size(), "the requests with a limit below the size");
		assertTrue(divided.stream().allMatch(bytes -> bytes < size), "a body above the limit in " + divided);
		assertEquals(listIn(0), Stream.concat(listIn(2).stream(), listIn(3).stream()).toList());
	}

	static Stream<Arguments> bodies() {
		String usual = "{ \"source\": \"%s\", \"tickets\": LIST }".formatted(PAD);
		return Stream.of(arguments("umlauts and characters of 3 and 4 bytes", "$.tickets", usual, """
				[ "Müller", "Straße", "日本", "😀", "Ärger" ]"""),
				arguments("characters with an escape", "$.tickets", usual, """
						[ "a\\"b", "c\\\\d", "e\\nf\\r", "\\t\\u0001\\u001f", "\\u007f\\u2028", "a/b", "<&'>" ]"""),
				arguments("large numbers", "$.tickets", usual, """
						[ 12345678901234567890123, 1.50, 1.5e300, -7, 0.000000001, 1E+2, 100000 ]"""),
				arguments("objects and lists", "$.tickets", usual, """
						[ { "id": 1, "note": null, "ä\\"": [] }, { "id": 2, "open": true, "tags": [ "x", [ 1, {} ] ] } ]"""),
				arguments("the full body", "$", "LIST", "[ \"%s\", 2, null, \"ü\" ]".formatted(PAD)),
				arguments("a list in a deeper place", "$.data[1].notes", """
						{ "source": "%s", "data": [ 1.50, { "notes": LIST } ], "last": false }""".formatted(PAD), "[ 1, 2, 3 ]"),
				arguments("other fields with each kind of character", "$.tickets", """
						{ "Größe \\"1\\"": "%s\\n日", "n": 1.5e300, "tickets": LIST, "all": [ 1, { "x": null } ] }"""
					.formatted(PAD), "[ \"a\", \"b\" ]"));
	}

	/// 9 tickets need 940 bytes, and 10 tickets need 1043 bytes.
	@ParameterizedTest(name = "maxBytes {0} and maxItems {1}")
	@CsvSource(nullValues = "none", value = { "1000, none, 9 9 7", "1043, none, 10 10 5", "1042, none, 9 9 7",
			"2587, none, 24 1", "1000, 10, 9 9 7", "1043, 11, 10 10 5", "1000, 100000, 9 9 7" })
	void sendEndsEachRequestBeforeTheTicketThatGoesAboveTheBytesWhenMaxItemsPermitsMoreTickets(int maxBytes,
			@Nullable Integer maxItems, String expected) {
		List<String> tickets = IntStream.rangeClosed(1, 25).mapToObj(i -> i % 10 + "x".repeat(99)).toList();

		send(withSplit(aNode("request", BODY), upToBytes(maxBytes, maxItems, OnError.STOP)), valuesWith(tickets));

		assertEquals(expected, sizesOfTheParts());
		assertEquals(tickets, ticketsIn(externalSystem).stream().flatMap(part -> ((List<?>) part).stream()).toList());
	}

	/// 3 large tickets need 1222 bytes.
	@Test
	void sendEndsEachRequestAtTheFirstLimitThatAppliesWhenTheTicketsHaveDifferentSizes() {
		String large = "x".repeat(400);

		send(withSplit(aNode("request", BODY), upToBytes(1000, 3, OnError.STOP)),
				valuesWith(List.of("a", "b", "c", large, large, large, "d", "e", "f")));

		assertEquals(List.of(List.of("a", "b", "c"), List.of(large, large), List.of(large, "d", "e"), List.of("f")),
				ticketsIn(externalSystem));
	}

	/// The body without a ticket has 30 bytes with the text `{note}`, so 10 tickets need 1059 bytes.
	@ParameterizedTest(name = "a value with {0} characters")
	@ValueSource(ints = { 100, 1 })
	void sendCountsThePlaceholderWithItsTextWhenTheValueOfTheItemIsLongerOrShorter(int characters) {
		NodeInput node = node("createTickets_1",
				operationWith("{ \"team\": \"{note}\", \"tickets\": \"%s\" }".formatted(TICKETS)),
				NodeConnectorFixture.aConnector(systemUrl()).withPublicItem("note", "n".repeat(characters)).build());
		FakeRunValues values = valuesWith(IntStream.rangeClosed(1, 10).mapToObj(_ -> "x".repeat(100)).toList());

		send(withSplit(node, upToBytes(1059, null, OnError.STOP)), values);
		send(withSplit(node, upToBytes(1058, null, OnError.STOP)), values);

		assertEquals("10 9 1", sizesOfTheParts());
		assertTrue(bodiesIn(externalSystem).stream()
			.allMatch(body -> ((Map<?, ?>) body).get("team").equals("n".repeat(characters))), "the value of the item");
	}

	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendSendsEachOtherTicketAndGivesTheNumberOfTheTicketWhen1TicketIsTooLargeAndTheNodeContinues(String type) {
		NodeResult result = send(withSplit(aNode(type, BODY), upToBytes(1000, null, OnError.CONTINUE)),
				valuesWith(ticketsWithALargeFifthOne()));

		assertDivided(3, 2, 1, List.of("request 1 element 4 ELEMENT_TOO_LARGE"), result);
		assertEquals(List.of(List.of(1, 2, 3, 4), IntStream.rangeClosed(6, 20).boxed().toList()), idsInTheRequests());
	}

	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendSendsNoNextRequestWhen1TicketIsTooLargeAndTheNodeStops(String type) {
		NodeResult result = send(withSplit(aNode(type, BODY), upToBytes(1000, null, OnError.STOP)),
				valuesWith(ticketsWithALargeFifthOne()));

		assertDivided(3, 1, 1, List.of("request 1 element 4 ELEMENT_TOO_LARGE"), result);
		assertEquals(List.of(List.of(1, 2, 3, 4)), idsInTheRequests());
	}

	/// `maxItems` permits the full list, and the tickets that are too large also do not go out together.
	@Test
	void sendGives1FailedRequestForEachTicketWhenSeveralTicketsAreTooLarge() {
		String large = "x".repeat(1000);

		NodeResult result = send(withSplit(aNode("request", BODY), upToBytes(1000, 100, OnError.CONTINUE)),
				valuesWith(List.of(large, large, "a", "b", large)));

		assertDivided(4, 1, 3, List.of("request 0 element 0 ELEMENT_TOO_LARGE", "request 1 element 1 ELEMENT_TOO_LARGE",
				"request 3 element 4 ELEMENT_TOO_LARGE"), result);
		assertEquals(Collections.nCopies(3, "/draft/nodes/createTickets_1"),
				divided(result).errors().stream().map(FailedPart::path).toList(), "the path of each error");
		assertEquals(List.of(List.of("a", "b")), ticketsIn(externalSystem));
	}

	@Test
	void sendSendsNothingWhenTheFirstTicketIsTooLargeAndTheNodeStops() {
		NodeResult result = send(withSplit(aNode("request", BODY), upToBytes(1000, null, OnError.STOP)),
				valuesWith(List.of("x".repeat(1000), "a")));

		assertDivided(2, 0, 1, List.of("request 0 element 0 ELEMENT_TOO_LARGE"), result);
		assertEquals(List.of(), sizesOfTheBodies());
	}

	/// The body with 1 ticket has 14 bytes, 2 quotes and the bytes of the letters.
	@ParameterizedTest(name = "{1} times {0}")
	@CsvSource({ "x, 984", "ü, 492", "日, 328" })
	void sendSendsATicketAloneOnlyWhenItsBodyHasNoMoreBytesThanTheLimit(String letter, int most) {
		NodeInput node = withSplit(aNode("request", BODY), upToBytes(1000, null, OnError.STOP));

		assertDivided(1, 1, 0, List.of(), send(node, valuesWith(List.of(letter.repeat(most)))));
		assertDivided(1, 0, 1, List.of("request 0 element 0 ELEMENT_TOO_LARGE"),
				send(node, valuesWith(List.of(letter.repeat(most + 1)))));

		assertEquals(List.of(1000), sizesOfTheBodies());
	}

	/// The body without a ticket has 1001 bytes.
	@ParameterizedTest(name = "split.onError {0}")
	@EnumSource
	void sendSendsAnEmptyListOnlyWhenItsBodyHasNoMoreBytesThanTheLimit(OnError onError) {
		NodeInput node = aNode("request",
				"{ \"source\": \"" + "x".repeat(975) + "\", \"tickets\": \"" + TICKETS + "\" }");

		NodeResult atTheLimit = send(withSplit(node, new NodeSplit("$.tickets", 100, 1001, onError, WhenEmpty.SEND)),
				valuesWith(List.of()));
		NodeResult aboveTheLimit = send(withSplit(node, new NodeSplit("$.tickets", 100, 1000, onError, WhenEmpty.SEND)),
				valuesWith(List.of()));

		assertDivided(1, 1, 0, List.of(), atTheLimit);
		assertDivided(1, 0, 1, List.of("request 0 ELEMENT_TOO_LARGE"), aboveTheLimit);
		assertEquals(List.of(1001), sizesOfTheBodies());
	}

	/// The same ticket is again too large in a second try.
	@Test
	void sendWaitsForNoNextTryWhenATicketIsTooLargeAndTheNodeHasARetry() {
		NodeInput node = withRetry(aNode("request", BODY), 3, 1);

		NodeResult result = send(withSplit(node, upToBytes(1000, null, OnError.CONTINUE)),
				valuesWith(List.of("x".repeat(1000), "a")));

		assertDivided(2, 1, 1, List.of("request 0 element 0 ELEMENT_TOO_LARGE"), result);
		assertEquals(List.<Duration>of(), wait.lengths());
		assertEquals(0, result.repeats());
	}

	@Test
	void sendGivesNoValueOfTheTicketWhenTheTicketIsTooLarge() {
		NodeResult result = send(withSplit(aNode("request", BODY), upToBytes(1000, null, OnError.STOP)),
				valuesWith(List.of(HIDDEN + "x".repeat(1000))));

		assertDivided(1, 0, 1, List.of("request 0 element 0 ELEMENT_TOO_LARGE"), result);
		String message = divided(result).errors().getFirst().message();
		assertAll(() -> assertTrue(message.contains("createTickets_1"), "the node in " + message),
				() -> assertFalse(message.contains(HIDDEN), "a value of the ticket in " + message),
				() -> assertFalse(result.toString().contains(HIDDEN), "a value of the ticket in " + result));
	}

	private NodeResult send(NodeInput node, FakeRunValues values) {
		return sendWithRepeats(action, node, List.of(), values, new RunKeptValues(clock),
				FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()), wait);
	}

	private static FakeRunValues valuesWith(List<?> tickets) {
		return new FakeRunValues().withValue(TICKETS, tickets);
	}

	private static List<Map<String, Object>> ticketsWithALargeFifthOne() {
		List<Map<String, Object>> tickets = new ArrayList<>();
		for (int id = 1; id <= 20; id++) {
			tickets.add(Map.of("id", id, "title", id == 5 ? "x".repeat(2000) : "Ticket " + id));
		}
		return tickets;
	}

	private static NodeInput aNode(String type, String body) {
		return type.equals("operation")
				? node("createTickets_1", operationWith(body), NodeConnectorFixture.aConnector(systemUrl()).build())
				: node("createTickets_1", """
						{ "type": "request", "method": "POST", "url": "%s", "request": { "body": %s } }"""
					.formatted(systemUrl() + TICKETS_PATH, body));
	}

	/// The node needs the authentication step `login`.
	private static String operationWith(String body) {
		return operationOf("POST", "{url}" + TICKETS_PATH, """
				"request": { "header": { "Authorization": "{bearer}" }, "body": %s }""".formatted(body));
	}

	private static String sizesOfTheParts() {
		return String.join(" ",
				ticketsIn(externalSystem).stream().map(part -> String.valueOf(((List<?>) part).size())).toList());
	}

	private static List<Integer> sizesOfTheBodies() {
		return externalSystem.findAll(anyRequestedFor(urlPathEqualTo(TICKETS_PATH)))
			.stream()
			.map(request -> request.getBody().length)
			.toList();
	}

	/// The divided list of 1 request, for a body of [#bodies].
	private static List<?> listIn(int request) {
		return switch (bodiesIn(externalSystem).get(request)) {
			case List<?> full -> full;
			case Map<?, ?> body when body.get("data") instanceof List<?> data -> (List<?>) ((Map<?, ?>) data.get(1)).get("notes");
			case Map<?, ?> body -> (List<?>) body.get("tickets");
			case Object other -> throw new AssertionError("No list in " + other);
		};
	}

	private static List<List<Object>> idsInTheRequests() {
		return ticketsIn(externalSystem).stream()
			.map(part -> ((List<?>) part).stream().<Object>map(ticket -> ((Map<?, ?>) ticket).get("id")).toList())
			.toList();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
