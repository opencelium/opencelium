package io.opencelium.execution.data;

import java.lang.ref.WeakReference;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.RequestFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertSameDigits;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_SCRIPTS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The run knows the references of each node from its start. When a node ends, the run keeps only the values of its
 * request and of its response that later nodes read:
 * <ul>
 * <li>A kept value has its JSON type and each digit, and a path with a wildcard keeps a list, also with 0 values.</li>
 * <li>The run writes a kept value as a JSON text and reads it again. So it can keep each value that a body can have,
 * also one that the JSON library refuses in its default settings.</li>
 * <li>The full body stays only for a reference to the full body. The run holds no other part of the request or of the
 * response.</li>
 * <li>A value that the request or the response does not have gives no error at the end of the node. The node that asks
 * gets the reason.</li>
 * <li>A question with a reference that the start did not name for the node is an error of the engine. It is never a
 * missing value, which a {@code ?} would hide.</li>
 * </ul>
 */
class ExecutionDataKeptValuesTest {

	private static final NodeRequest REQUEST = RequestFixture.request("""
			{"path": {"group": "network"}, "query": {"state": "new", "limit": 50},
			 "header": {"Accept": "application/json", "X-Trace": "4712"}, "body": {"Title": "Router 7", "Room": "A 7"}}""");

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	/** No node reads the title and the header Server. */
	@Test
	void nodeEndedKeepsOnlyTheValuesOfTheReferencesWhenTheResponseHasMoreValues() {
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS,
					Map.of("updateCI_1", List.of("{#createCI_1.rs.body.$.id}"), "reader_1",
							List.of("{#createCI_1.rs.header.$.Location}", "{#createCI_1.rs.status}")))
			.nodeEnds("createCI_1",
					new ReceivedResponse(201,
							Map.of("Content-Type", List.of("application/json"), "Location", List.of("/ci/4711"),
									"Server", List.of("nginx")),
							"{\"id\": 4711, \"title\": \"Router\"}"));

		assertEquals(Set.of("4711", "\"/ci/4711\"", "201"), run.data().keptValues());
	}

	@Test
	void nodeEndedKeepsNoValueWhenNoNodeReadsTheResponse() {
		RunFixture run = run("{#getCI_2.rs.body.$.id}").nodeEnds("getCI_1", json("{\"id\": 4711}"));

		assertEquals(Set.of(), run.data().keptValues());
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "$.id | 4711", "$.price | 1.10", "$.serial | 12345678901234567890123", "$.code | \"4711\"",
					"$.active | true", "$.room | null", "$.place | {\"name\":\"A 7\"}",
					"$.ports[*].name | [\"eth0\",\"eth1\"]", "$.ports[*].unknown | []" })
	void nodeEndedKeepsTheJsonTypeAndEachDigitWhenALaterNodeReadsTheValue(String path, String expected) {
		String reference = "{#createCI_1.rs.body." + path + "}";
		RunFixture run = run(reference).nodeEnds("createCI_1", json("""
				{"id": 4711, "price": 1.10, "serial": 12345678901234567890123, "code": "4711", "active": true,
				 "room": null, "place": {"name": "A 7"}, "ports": [{"name": "eth0"}, {"name": "eth1"}]}"""));

		assertAll(() -> assertEquals(Set.of(expected), run.data().keptValues()),
				() -> assertEquals(expected, jsonOf(assertInstanceOf(Value.class, run.ask(reference)).value())));
	}

	/** Each body is in the limits of a run. The kept text has 1 value, and the reader gets that value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesAboveADefaultOfTheJsonLibrary")
	void answerGivesTheValueWhenItIsAboveADefaultLimitOfTheJsonLibrary(String description, String path, String body,
			Consumer<Object> assertion) {
		String reference = "{#getCI_1.rs.body." + path + "}";
		RunFixture run = run(reference).nodeEnds("getCI_1", json(body));

		assertAll(() -> assertEquals(1, run.data().keptValues().size()),
				() -> assertion.accept(assertInstanceOf(Value.class, run.ask(reference)).value()));
	}

	/**
	 * The defaults are 50,000 characters of a name, 1,000 digits of a number with its exponent, and 1,000 levels. The
	 * number has 999 digits and an exponent with 1 digit, and its text form in Java has an exponent with 4 digits. The
	 * path with 2 names gives a list with 1 object, so the value has 1 level more than the body.
	 */
	static Stream<Arguments> valuesAboveADefaultOfTheJsonLibrary() {
		String name = "n".repeat(50_001);
		String number = "7".repeat(999) + "e5";
		return Stream.of(
				value("a name with 50,001 characters", "$.place", "{\"place\": {\"" + name + "\": \"Router\"}}",
						value -> assertEquals(Map.of(name, "Router"), value)),
				value("a number with 1,003 digits in its text form", "$.number", "{\"number\": " + number + "}",
						value -> assertSameDigits(number, value)),
				value("a value with 1,001 levels", "$['title','deep']",
						"{\"title\": \"Router\", \"deep\": " + "[".repeat(999) + "]".repeat(999) + "}",
						value -> assertEquals(List.of(Map.of("title", "Router", "deep", arrays(999))), value)));
	}

	/** The text form of Java has the exponent 2147483648 for this number, and no reader accepts such an exponent. */
	@Test
	void answerGivesTheNumberWhenItsExponentIsTheLargestOne() {
		String number = "12e2147483647";
		RunFixture run = run("{#getCI_1.rs.body.$.number}").nodeEnds("getCI_1", json("{\"number\": " + number + "}"));

		assertEquals(new Value(new BigDecimal(number), false), run.ask("{#getCI_1.rs.body.$.number}"));
	}

	private static Arguments value(String description, String path, String body, Consumer<Object> assertion) {
		return arguments(description, path, body, assertion);
	}

	/** @return an empty array in other arrays, with the number of levels in all */
	private static List<Object> arrays(int levels) {
		List<Object> arrays = List.of();
		for (int i = 1; i < levels; i++) {
			arrays = List.of(arrays);
		}
		return arrays;
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("bodiesInFull")
	void nodeEndedKeepsTheFullBodyWhenAReferenceReadsTheFullBody(ReceivedResponse response, String expected) {
		RunFixture run = run("{#getCI_1.rs.body.$}").nodeEnds("getCI_1", response);

		assertEquals(Set.of(expected), run.data().keptValues());
	}

	static Stream<Arguments> bodiesInFull() {
		return Stream.of(arguments(json("{\"id\":4711,\"title\":\"Router\"}"), "{\"id\":4711,\"title\":\"Router\"}"),
				arguments(ResponseFixture.ofType("application/xml", "<ci>4711</ci>"), "\"<ci>4711</ci>\""));
	}

	/** The memory of the body becomes free only when no part of the run holds the body. */
	@Test
	void nodeEndedHoldsNoBodyWhenALaterNodeReadsOneValueOfIt() {
		RunFixture run = run("{#createCI_1.rs.body.$.id}");
		WeakReference<String> body = bodyOfTheEndedNode(run);

		for (int i = 0; i < 20 && !body.refersTo(null); i++) {
			System.gc();
		}

		assertTrue(body.refersTo(null), "the run holds no body");
		assertSameDigits("4711", assertInstanceOf(Value.class, run.ask("{#createCI_1.rs.body.$.id}")).value());
	}

	/** A method of its own, so that no variable of the test holds the response. */
	private static WeakReference<String> bodyOfTheEndedNode(RunFixture run) {
		ReceivedResponse response = ResponseFixture.jsonOfBytes(MB);
		run.nodeEnds("createCI_1", response);
		return new WeakReference<>(response.body());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("responsesWithoutTheValue")
	void nodeEndedGivesNoErrorWhenTheResponseDoesNotHaveTheValue(MissingReason reason, ReceivedResponse response) {
		RunFixture run = run("{#getCI_1.rs.body.$.id}").nodeEnds("getCI_1", response);

		assertAll(() -> assertEquals(Set.of(), run.data().keptValues()),
				() -> assertEquals(new Missing(reason), run.ask("{#getCI_1.rs.body.$.id}")));
	}

	static Stream<Arguments> responsesWithoutTheValue() {
		return Stream.of(arguments(MissingReason.NO_PLACE, json("{\"title\": \"Router\"}")),
				arguments(MissingReason.NO_PART, ResponseFixture.withoutBody()),
				arguments(MissingReason.NOT_READABLE, ResponseFixture.ofType("application/xml", "<id>4711</id>")));
	}

	/** No node reads the other values of the 4 parts of the request. */
	@Test
	void nodeEndedKeepsOnlyTheValuesOfTheReferencesWhenTheRequestHasMoreValues() {
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS,
					Map.of("updateCI_1", List.of("{#createCI_1.rq.body.$.Title}", "{#createCI_1.rs.body.$.id}"),
							"reader_1", List.of("{#createCI_1.rq.query.$.state}", "{#createCI_1.rq.header.$.Accept}")))
			.nodeEnds("createCI_1", REQUEST, json("{\"id\": 4711, \"title\": \"Router\"}"));

		assertEquals(Set.of("\"Router 7\"", "4711", "\"new\"", "\"application/json\""), run.data().keptValues());
	}

	@Test
	void nodeEndedKeepsNoValueOfTheRequestWhenNoNodeReadsIt() {
		RunFixture run = run("{#createCI_1.rs.body.$.id}", "{#getCI_2.rq.body.$.Title}").nodeEnds("createCI_1",
				REQUEST, json("{\"id\": 4711}"));

		assertEquals(Set.of("4711"), run.data().keptValues());
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#createCI_1.rq.body.$} | {\"Title\":\"Router 7\",\"Room\":\"A 7\"}",
					"{#createCI_1.rq.query.$} | {\"state\":\"new\",\"limit\":50}",
					"{#createCI_1.rq.query} | {\"state\":\"new\",\"limit\":50}",
					"{#createCI_1.rq.path} | {\"group\":\"network\"}",
					"{#createCI_1.rq.header} | {\"Accept\":\"application/json\",\"X-Trace\":\"4712\"}" })
	void nodeEndedKeepsTheFullPartWhenAReferenceReadsTheFullPartOfTheRequest(String reference, String expected) {
		RunFixture run = run(reference).nodeEnds("createCI_1", REQUEST, ResponseFixture.withoutBody());

		assertEquals(Set.of(expected), run.data().keptValues());
	}

	@Test
	void nodeEndedWithoutResponseKeepsOnlyTheValueOfTheReferenceWhenTheRequestHasMoreValues() {
		RunFixture run = run("{#createCI_1.rq.body.$.Title}", "{#createCI_1.rs.status}")
			.nodeEndsWithoutResponse("createCI_1", REQUEST);

		assertEquals(Set.of("\"Router 7\""), run.data().keptValues());
	}

	@Test
	void keptValuesHasTheValueOfTheRequestUntilTheLastReaderEndsWhenTwoNodesReadIt() {
		List<String> title = List.of("{#createCI_1.rq.body.$.Title}");
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, Map.of("branch_1", title, "branch_2", title))
			.nodeEnds("createCI_1", REQUEST, ResponseFixture.withoutBody());

		run.nodeEnds("branch_1", REQUEST, ResponseFixture.withoutBody());
		Set<String> afterTheFirstReader = run.data().keptValues();
		run.nodeEndsWithoutResponse("branch_2", REQUEST);

		assertAll(() -> assertEquals(Set.of("\"Router 7\""), afterTheFirstReader),
				() -> assertEquals(Set.of(), run.data().keptValues()));
	}

	@Test
	void nodeEndedHoldsNoBodyOfTheRequestWhenALaterNodeReadsOneValueOfIt() {
		RunFixture run = run("{#createCI_1.rq.body.$.id}");
		WeakReference<Map<String, Object>> body = bodyOfTheRequestOfTheEndedNode(run);

		for (int i = 0; i < 20 && !body.refersTo(null); i++) {
			System.gc();
		}

		assertTrue(body.refersTo(null), "the run holds no body");
		assertSameDigits("4711", assertInstanceOf(Value.class, run.ask("{#createCI_1.rq.body.$.id}")).value());
	}

	/** A method of its own, so that no variable of the test holds the request. */
	private static WeakReference<Map<String, Object>> bodyOfTheRequestOfTheEndedNode(RunFixture run) {
		Map<String, Object> body = new HashMap<>(Map.of("id", 4711, "text", "x".repeat(MB)));
		run.nodeEnds("createCI_1", RequestFixture.withBody(body), ResponseFixture.withoutBody());
		return new WeakReference<>(body);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|',
			value = { "NO_PLACE | {\"body\": {\"Room\": \"A 7\"}}", "NO_PART | {\"query\": {\"Title\": \"Router 7\"}}" })
	void nodeEndedGivesNoErrorWhenTheRequestDoesNotHaveTheValue(MissingReason reason, String request) {
		RunFixture run = run("{#createCI_1.rq.body.$.Title}").nodeEnds("createCI_1",
				RequestFixture.request(request), ResponseFixture.withoutBody());

		assertAll(() -> assertEquals(Set.of(), run.data().keptValues()),
				() -> assertEquals(new Missing(reason), run.ask("{#createCI_1.rq.body.$.Title}")));
	}

	/** The run has a value for the first 2 references, and none for the others. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createCI_1.rs.body.$.title}", "{#createCI_1.rs.status}",
			"{#createCI_1.rs.body.$.unknown?}", "{#getCI_2.rs.body.$.id?}", "{#webhook.body.$.id?}",
			"{#global.limit?}" })
	void answerThrowsIllegalStateExceptionWhenTheStartDidNotNameTheReference(String reference) {
		RunFixture run = run("{#createCI_1.rs.body.$.id}").nodeEnds("createCI_1",
				json("{\"id\": 4711, \"title\": \"Router\"}"));

		assertThrows(IllegalStateException.class, () -> run.ask(reference));
	}

	/** The start names only the {@code id} in the result of the script. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#script_1.result}", "{#script_1.result.$.title?}", "{#script_1.rs.body.$.id}",
			"{#getCIs_1.rs.body.$.id}" })
	void answerThrowsIllegalStateExceptionWhenTheStartNamesOnlyAnotherPlaceInTheResultOfAScript(String reference) {
		RunFixture run = RunFixture.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS,
				Map.of("reader_1", List.of("{#script_1.result.$.id}")));

		assertThrows(IllegalStateException.class, () -> run.ask(reference));
	}

	/** The value stays only for the nodes that the start names, so another node could find it or not. */
	@Test
	void answerThrowsIllegalStateExceptionWhenTheStartNamesTheReferenceOnlyForAnotherNode() {
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS,
					Map.of("updateCI_1", List.of("{#createCI_1.rs.body.$.id}"), "reader_1",
							List.of("{#createCI_1.rs.status}")))
			.nodeEnds("createCI_1", json("{\"id\": 4711}"));

		assertThrows(IllegalStateException.class, () -> run.ask("reader_1", "{#createCI_1.rs.body.$.id}"));
	}

	/** @return a run whose last node has the references */
	private static RunFixture run(String... references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, references);
	}

}
