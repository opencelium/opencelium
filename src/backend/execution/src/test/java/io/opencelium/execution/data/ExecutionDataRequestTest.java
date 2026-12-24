package io.opencelium.execution.data;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.bodyOfLevels;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.request;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.withBody;
import static io.opencelium.execution.testsupport.fixture.RequestFixture.withQueryAndBody;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_LOOPS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A later node reads the request of a node with a reference:
 * <ul>
 * <li>{@code rq.path}, {@code rq.query}, {@code rq.header} and {@code rq.body} give a value of that part of the request.
 * The value keeps its JSON type and each digit, and a path with a wildcard gives a list. The name of a header is not
 * case-sensitive.</li>
 * <li>A placeholder outside an expression stays a placeholder, also when its item is public and has a value. A text that
 * looks like a reference stays that text too.</li>
 * <li>Without a value, the answer has 1 reason: the request does not have the part, or the path finds no place, also in a
 * body that is a text. A node without a response still has its request.</li>
 * <li>A part above the size, the levels or the digits that a path can read gives an error, but only to the node that
 * reads the part. The end of the node gives no error, and the other parts keep their values.</li>
 * <li>In a LOOP, each round has its own request, with the same round selectors and the same index in a path as for a
 * response.</li>
 * <li>A request does not change after its node ends, and no text form and no error shows a value.</li>
 * </ul>
 */
class ExecutionDataRequestTest {

	private static final String TITLE = "{#createCI_1.rq.body.$.Title}";

	private static final String ID = "{#createCI_1.rq.body.$.id}";

	/** A run in which a path reads a body of 1 MB or less. */
	private static final PathLimits ONE_MB = new PathLimits(1, 5, 1000);

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#createCI_1.rq.body.$.Title} | \"Router 7\"", "{#createCI_1.rq.path.$.group} | \"network\"",
					"{#createCI_1.rq.query.$.state} | \"new\"", "{#createCI_1.rq.query.$.limit} | 50",
					"{#createCI_1.rq.header.$.Accept} | \"application/json\"",
					"{#createCI_1.rq.header.$.accept} | \"application/json\"" })
	void answerGivesTheValueWhenTheReferenceReadsAPartOfTheRequest(String reference, String expected) {
		RunFixture run = run(reference).nodeEnds("createCI_1", request("""
				{"path": {"group": "network"}, "query": {"state": "new", "limit": 50},
				 "header": {"Accept": "application/json"}, "body": {"Title": "Router 7"}}"""),
				json("{\"id\": 4711, \"Title\": \"another title\"}"));

		assertValue(expected, run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "$.price | 1.10", "$.serial | 12345678901234567890123", "$.code | \"4711\"", "$.active | true",
					"$.room | null", "$.place | {\"name\":\"A 7\"}", "$.ports[1].name | \"eth1\"",
					"$.ports[*].name | [\"eth0\",\"eth1\"]", "$.ports[*].unknown | []" })
	void answerGivesTheValueWithItsJsonTypeWhenTheReferenceReadsTheBodyOfTheRequest(String path, String expected) {
		String reference = "{#createCI_1.rq.body." + path + "}";
		RunFixture run = run(reference).nodeEnds("createCI_1", request("""
				{"body": {"price": 1.10, "serial": 12345678901234567890123, "code": "4711", "active": true, "room": null,
				          "place": {"name": "A 7"}, "ports": [{"name": "eth0"}, {"name": "eth1"}]}}"""),
				ResponseFixture.withoutBody());

		assertValue(expected, run.ask(reference));
	}

	@ParameterizedTest(name = "{0} of {1}")
	@CsvSource(delimiter = '|',
			value = { "rq.query | {\"query\": {\"state\": \"new\", \"limit\": 50}} | {\"state\":\"new\",\"limit\":50}",
					"rq.body | {\"body\": {\"Title\": \"Router 7\"}} | {\"Title\":\"Router 7\"}",
					"rq.body | {\"body\": \"Router 7\"} | \"Router 7\"", "rq.body | {\"body\": [1, 2]} | [1,2]",
					"rq.body | {\"body\": null} | null" })
	void answerGivesTheFullPartWhenTheReferenceHasOnlyTheRootOfThePath(String part, String request, String expected) {
		String reference = "{#createCI_1." + part + ".$}";
		RunFixture run = run(reference).nodeEnds("createCI_1", request(request), ResponseFixture.withoutBody());

		assertValue(expected, run.ask(reference));
	}

	/** The 2 names name 1 header, because the name of a header is not case-sensitive. */
	@Test
	void answerGivesOneTextWhenAHeaderOfTheRequestHasTwoValues() {
		String reference = "{#createCI_1.rq.header.$.Accept}";
		RunFixture run = run(reference).nodeEnds("createCI_1",
				request("{\"header\": {\"Accept\": \"text/html\", \"accept\": \"application/json\"}}"),
				ResponseFixture.withoutBody());

		assertValue("\"text/html, application/json\"", run.ask(reference));
	}

	/** The 2 nodes have the same connector. Its items {@code url} and {@code user} are public and have a value. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#createCI_1.rq.header.$.X-User} | \"{user}\"",
					"{#createCI_1.rq.query.$.link} | \"{url}/ci/4711\"", "{#createCI_1.rq.body.$.Link} | \"{url}\"",
					"{#createCI_1.rq.body.$.Password} | \"{password}\"",
					"{#createCI_1.rq.body.$.Note} | \"{#global.limit}\"" })
	void answerGivesTheSameTextWhenATextOfTheRequestHasAPlaceholderOrLooksLikeAReference(String reference,
			String expected) {
		Map<String, String> publicValues = Map.of("url", "https://cmdb.example.com", "user", "opencelium");
		RunFixture run = RunStartFixture.aStart(reference, "{#global.limit}")
			.withGlobalVariable("limit", 50)
			.withPublicValues("createCI_1", publicValues)
			.withPublicValues("reader_1", publicValues)
			.run(THREADS)
			.nodeEnds("createCI_1", request("""
					{"query": {"link": "{url}/ci/4711"}, "header": {"X-User": "{user}"},
					 "body": {"Link": "{url}", "Password": "{password}", "Note": "{#global.limit}"}}"""),
					ResponseFixture.withoutBody());

		assertValue(expected, run.ask(reference));
	}

	/** The response has a header and a body, but the answer is about the request. */
	@ParameterizedTest(name = "{0} of {1}")
	@CsvSource(delimiter = '|',
			value = { "{#createCI_1.rq.path.$.id} | "
							+ "{\"query\": {\"id\": 1}, \"header\": {\"id\": \"1\"}, \"body\": {\"id\": 1}}",
					"{#createCI_1.rq.query.$.id} | "
							+ "{\"path\": {\"id\": 1}, \"header\": {\"id\": \"1\"}, \"body\": {\"id\": 1}}",
					"{#createCI_1.rq.header.$.id} | "
							+ "{\"path\": {\"id\": 1}, \"query\": {\"id\": 1}, \"body\": {\"id\": 1}}",
					"{#createCI_1.rq.body.$.id} | "
							+ "{\"path\": {\"id\": 1}, \"query\": {\"id\": 1}, \"header\": {\"id\": \"1\"}}",
					"{#createCI_1.rq.body.$} | {}" })
	void answerGivesNoPartWhenTheRequestDoesNotHaveThePart(String reference, String request) {
		RunFixture run = run(reference).nodeEnds("createCI_1", request(request), json("{\"id\": 4711}"));

		assertEquals(new Missing(MissingReason.NO_PART), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createCI_1.rq.path.$.unknown}", "{#createCI_1.rq.query.$.unknown}",
			"{#createCI_1.rq.header.$.unknown}", "{#createCI_1.rq.body.$.unknown}", "{#createCI_1.rq.body.$.id.x}" })
	void answerGivesNoPlaceWhenThePathFindsNoPlaceInTheRequest(String reference) {
		RunFixture run = run(reference).nodeEnds("createCI_1", request("""
				{"path": {"id": 1}, "query": {"id": 1}, "header": {"id": "1"}, "body": {"id": 1}}"""),
				json("{\"unknown\": 4711}"));

		assertEquals(new Missing(MissingReason.NO_PLACE), run.ask(reference));
	}

	/** The body of a request is a JSON value, whatever its media type. The last text looks like JSON. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"body\": \"abc\"}",
			"{\"header\": {\"Content-Type\": \"text/plain\"}, \"body\": \"abc\"}",
			"{\"body\": \"{\\\"id\\\": 4711}\"}" })
	void answerGivesNoPlaceWhenThePathReadsABodyOfTheRequestThatIsAText(String request) {
		RunFixture run = run(ID).nodeEnds("createCI_1", request(request), json("{\"id\": 4711}"));

		assertEquals(new Missing(MissingReason.NO_PLACE), run.ask(ID));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesInTheLimits")
	void answerGivesTheValueWhenTheBodyOfTheRequestIsInTheLimits(String description, Object body) {
		RunFixture run = RunFixture.start(THREADS, ONE_MB, ID).nodeEnds("createCI_1", withBody(body),
				ResponseFixture.withoutBody());

		assertValue("4711", run.ask(ID));
	}

	static Stream<Arguments> bodiesInTheLimits() {
		return Stream.of(arguments("1,000 levels", bodyOfLevels(1000)),
				arguments("less than 1 MB", Map.of("id", 4711, "text", "x".repeat(MB - 1000))));
	}

	/** The query of the same request has its value. */
	@ParameterizedTest(name = "{0}: {1}, {2}")
	@MethodSource("bodiesAboveALimit")
	void answerNamesTheLimitOnlyForTheBodyWhenTheBodyOfTheRequestIsAboveIt(ExceededLimit limit, String reference,
			String description, Object body) {
		String state = "{#createCI_1.rq.query.$.state}";
		RunFixture run = RunFixture.start(THREADS, ONE_MB, reference, state).nodeEnds("createCI_1",
				withQueryAndBody(body), ResponseFixture.withoutBody());

		assertAll(() -> assertEquals(new AboveLimit(limit), run.ask(reference)),
				() -> assertValue("\"new\"", run.ask(state)));
	}

	@Test
	void answerNamesTheLimitOnlyForTheQueryWhenTheQueryOfTheRequestIsAboveIt() {
		String query = "{#createCI_1.rq.query.$.state}";
		NodeRequest request = new NodeRequest(new RequestPart.None(),
				new RequestPart.Content(Map.of("state", "new", "text", "x".repeat(MB + 1))), new RequestPart.None(),
				new RequestPart.Content(Map.of("id", 4711)));
		RunFixture run = RunFixture.start(THREADS, ONE_MB, query, ID).nodeEnds("createCI_1", request,
				ResponseFixture.withoutBody());

		assertAll(() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), run.ask(query)),
				() -> assertValue("4711", run.ask(ID)));
	}

	/** Each text alone has more than 1 MB in UTF-8, and the last one has 2 bytes for each character. */
	static Stream<Arguments> bodiesAboveALimit() {
		String fullBody = "{#createCI_1.rq.body.$}";
		Object deep = bodyOfLevels(1001);
		Object large = Map.of("id", 4711, "text", "x".repeat(MB + 1));
		Object largeInUtf8 = Map.of("id", 4711, "text", "\u00e9".repeat(MB / 2 + 1));
		return Stream.of(arguments(ExceededLimit.LEVELS, ID, "1,001 levels", deep),
				arguments(ExceededLimit.LEVELS, fullBody, "1,001 levels", deep),
				arguments(ExceededLimit.RESPONSE_SIZE, ID, "more than 1 MB", large),
				arguments(ExceededLimit.RESPONSE_SIZE, fullBody, "more than 1 MB", large),
				arguments(ExceededLimit.RESPONSE_SIZE, ID, "2 bytes for each character", largeInUtf8),
				arguments(ExceededLimit.DIGITS, ID, "a number with 1,001 digits",
						Map.of("id", 4711, "number", new BigInteger("1".repeat(1001)))));
	}

	@Test
	void answerGivesTheValueOfTheRequestWhenTheNodeGotNoResponse() {
		RunFixture run = run(TITLE, "{#createCI_1.rs.status}").nodeEndsWithoutResponse("createCI_1",
				request("{\"body\": {\"Title\": \"Router 7\"}}"));

		assertAll(() -> assertValue("\"Router 7\"", run.ask(TITLE)),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("{#createCI_1.rs.status}")));
	}

	/** The node ended in the 2 rounds before a node asks, so the answer cannot be the last request of the node. */
	@ParameterizedTest(name = "round {0}")
	@CsvSource({ "0, Router", "1, Switch" })
	void answerGivesTheRequestOfTheOwnRoundWhenTheNodeEndedInEachRound(int round, String title) {
		RunFixture run = runWithLoops(Map.of("closeCI_1", List.of(TITLE))).loopStarts("loop_1", List.of(), "[1, 2]");
		createCi(run, 0, "{\"body\": {\"Title\": \"Router\"}}");
		createCi(run, 1, "{\"body\": {\"Title\": \"Switch\"}}");

		assertValue("\"" + title + "\"", run.ask("closeCI_1", List.of(round), TITLE));
	}

	/** The request of round 1 has no body, and the node did not execute in round 2. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#createCI_1[*].rq.body.$.Title} | [\"Router\",null,null,\"Switch\"]",
					"{#createCI_1[0].rq.body.$.Title} | \"Router\"", "{#createCI_1[-1].rq.body.$.Title} | \"Switch\"",
					"{#createCI_1[*].rq.query.$.id} | [101,102,null,104]" })
	void answerGivesTheValuesOfTheSelectedRoundsWhenTheReferenceReadsTheRequest(String reference, String expected) {
		RunFixture run = afterTheLoop(reference);

		assertValue(expected, run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#createCI_1[1].rq.body.$.Title} | NO_PART", "{#createCI_1[2].rq.body.$.Title} | NOT_EXECUTED",
					"{#createCI_1[4].rq.body.$.Title} | NO_ROUND" })
	void answerGivesTheReasonWhenTheRequestOfTheSelectedRoundHasNoValue(String reference, MissingReason reason) {
		RunFixture run = afterTheLoop(reference);

		assertEquals(new Missing(reason), run.ask(reference));
	}

	/** @return a run whose last node has the reference, after a LOOP with 4 rounds */
	private static RunFixture afterTheLoop(String reference) {
		RunFixture run = runWithLoops(Map.of("reader_1", List.of(reference))).loopStarts("loop_1", List.of(),
				"[1, 2, 3, 4]");
		createCi(run, 0, "{\"query\": {\"id\": 101}, \"body\": {\"Title\": \"Router\"}}");
		createCi(run, 1, "{\"query\": {\"id\": 102}}");
		run.readsEnd("createCI_1", List.of(2));
		createCi(run, 3, "{\"query\": {\"id\": 104}, \"body\": {\"Title\": \"Switch\"}}");
		for (int round = 0; round < 4; round++) {
			run.roundEnds("loop_1", List.of(round));
		}
		return run.loopEnds("loop_1", List.of());
	}

	private static void createCi(RunFixture run, int round, String request) {
		run.nodeEnds("createCI_1", List.of(round), request(request), json("{\"id\": 4711}"));
	}

	/** Each part of a request can have a list, not only the body. */
	@ParameterizedTest(name = "{0} in round {1}")
	@CsvSource(delimiter = '|',
			value = { "{#getCIs_1.rq.body.$.ids[{#loop_1.index}]} | 0 | 101",
					"{#getCIs_1.rq.body.$.ids[{#loop_1.index}]} | 1 | 102",
					"{#getCIs_1.rq.query.$.states[{#loop_1.index}]} | 0 | \"new\"",
					"{#getCIs_1.rq.query.$.states[{#loop_1.index}]} | 1 | \"open\"" })
	void answerGivesThePlaceWithTheNumberOfTheRoundWhenThePathOfARequestHasAnIndex(String reference, int round,
			String expected) {
		RunFixture run = runWithLoops(Map.of("createCI_1", List.of(reference)))
			.nodeEnds("getCIs_1", List.of(),
					request("{\"query\": {\"states\": [\"new\", \"open\"]}, \"body\": {\"ids\": [101, 102]}}"),
					ResponseFixture.withoutBody())
			.loopStarts("loop_1", List.of(), "[1, 2]");

		assertValue(expected, run.ask("createCI_1", List.of(round), reference));
	}

	@Test
	void answerGivesTheRequestOfTheEndWhenTheEngineChangesTheValueAfterIt() {
		String reference = "{#createCI_1.rq.body.$}";
		Map<String, Object> body = new HashMap<>(Map.of("Title", "Router 7"));
		RunFixture run = run(reference).nodeEnds("createCI_1", withBody(body), ResponseFixture.withoutBody());

		body.put("Title", "Switch");

		assertValue("{\"Title\":\"Router 7\"}", run.ask(reference));
	}

	@Test
	void nodeEndedThrowsIllegalStateExceptionAndKeepsTheRequestWhenTheNodeHasEnded() {
		String second = "Second-" + UUID.randomUUID();
		NodeRequest secondRequest = request("{\"body\": {\"Title\": \"" + second + "\"}}");
		RunFixture run = run(TITLE).nodeEnds("createCI_1", request("{\"body\": {\"Title\": \"Router 7\"}}"),
				ResponseFixture.withoutBody());

		IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> run.nodeEnds("createCI_1", secondRequest, ResponseFixture.withoutBody()));
		IllegalStateException refusedWithoutResponse = assertThrows(IllegalStateException.class,
				() -> run.nodeEndsWithoutResponse("createCI_1", secondRequest));

		assertAll(() -> assertValue("\"Router 7\"", run.ask(TITLE)),
				() -> assertFalse(String.valueOf(refused.getMessage()).contains(second), "a value in the message"),
				() -> assertFalse(String.valueOf(refusedWithoutResponse.getMessage()).contains(second),
						"a value in the message"));
	}

	@Test
	void toStringShowsNoValueWhenTheRequestHasAValue() {
		String credential = "Credential-" + UUID.randomUUID();
		NodeRequest request = withBody(Map.of("Token", credential));

		assertAll(() -> assertFalse(request.body().toString().contains(credential), "a value in the text of a part"),
				() -> assertFalse(request.toString().contains(credential), "a value in the text of the request"));
	}

	/** @return a run whose last node has the references */
	private static RunFixture run(String... references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, references);
	}

	/** @return a run with the references of each node, in the order {@link RunFixture#ORDER_WITH_LOOPS} */
	private static RunFixture runWithLoops(Map<String, List<String>> references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_LOOPS, references);
	}

}
