package io.opencelium.execution.data;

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
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertSameDigits;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_SCRIPTS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A later node reads the response of a node outside a LOOP with a reference:
 * <ul>
 * <li>{@code rs.status} gives the status code as a number, {@code rs.header} gives a header as a text, and
 * {@code rs.body} gives a value of the body. The value keeps its JSON type and each digit, and it has no secret
 * mark.</li>
 * <li>A path with a wildcard gives a list, also with 0 values. A JSON {@code null} is the value {@code null}.</li>
 * <li>Without a value, the answer has 1 reason: the node did not execute or got no response, the response has no body, a
 * path other than {@code $} reads a body that is a text, or the path finds no place. A script that did not execute has no
 * result, and the reason is the same.</li>
 * <li>A text of a response is only data, also when it looks like a placeholder or a reference.</li>
 * <li>A result does not change after its node ends. No text form of an answer and no error shows a value.</li>
 * </ul>
 */
class ExecutionDataResponseTest {

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@Test
	void answerGivesTheStatusCodeAsANumberWhenTheReferenceReadsTheStatus() {
		RunFixture run = run("{#createCI_1.rs.status}").nodeEnds("createCI_1",
				new ReceivedResponse(201, Map.of(), ""));

		assertNumber("201", run.ask("{#createCI_1.rs.status}"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createCI_1.rs.header.$.Location}", "{#createCI_1.rs.header.$.location}" })
	void answerGivesTheHeaderAsATextWhenTheReferenceReadsAHeader(String reference) {
		RunFixture run = run(reference).nodeEnds("createCI_1",
				ResponseFixture.headers(Map.of("Location", List.of("/ci/4711"))));

		assertEquals(new Value("/ci/4711", false), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "{#getCI_1.rs.header.$.Allow} | GET, PUT",
					"{#getCI_1.rs.header.$.cookies} | session=abc123; theme=dark",
					"{#getCI_1.rs.header.$.cookies.session} | abc123" })
	void answerGivesOneTextWhenAHeaderHasTwoValues(String reference, String expected) {
		RunFixture run = run(reference).nodeEnds("getCI_1", ResponseFixture.headers(
				Map.of("Allow", List.of("GET", "PUT"), "Set-Cookie", List.of("session=abc123; Path=/", "theme=dark"))));

		assertEquals(new Value(expected, false), run.ask(reference));
	}

	@Test
	void answerGivesEachHeaderWhenTheReferenceToTheHeadersHasNoPath() {
		RunFixture run = run("{#getCI_1.rs.header}").nodeEnds("getCI_1", ResponseFixture.headers(
				Map.of("Allow", List.of("GET", "PUT"), "Location", List.of("/ci/4711"))));

		assertEquals(new Value(Map.of("Allow", "GET, PUT", "Location", "/ci/4711"), false),
				run.ask("{#getCI_1.rs.header}"));
	}

	@Test
	void answerGivesTheValueAtThePlaceWithEachDigitWhenTheReferenceReadsANumberOfTheBody() {
		RunFixture run = run("{#createCI_1.rs.body.$.id}", "{#createCI_1.rs.body.$.price}",
				"{#createCI_1.rs.body.$.serial}")
			.nodeEnds("createCI_1", json("{\"id\": 4711, \"price\": 1.10, \"serial\": 12345678901234567890123}"));

		assertAll(() -> assertNumber("4711", run.ask("{#createCI_1.rs.body.$.id}")),
				() -> assertNumber("1.10", run.ask("{#createCI_1.rs.body.$.price}")),
				() -> assertNumber("12345678901234567890123", run.ask("{#createCI_1.rs.body.$.serial}")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesOfABody")
	void answerGivesTheValueWithItsJsonTypeWhenTheReferenceReadsTheBody(String reference, Object expected) {
		RunFixture run = run(reference).nodeEnds("createCI_1", json("""
				{"code": "4711", "active": true, "place": {"room": "A 7"}, "names": ["eth0", "eth1"],
				 "ports": [{"name": "eth0"}, {"name": null}]}"""));

		assertEquals(new Value(expected, false), run.ask(reference));
	}

	static Stream<Arguments> valuesOfABody() {
		return Stream.of(arguments("{#createCI_1.rs.body.$.code}", "4711"),
				arguments("{#createCI_1.rs.body.$.active}", true),
				arguments("{#createCI_1.rs.body.$.place}", Map.of("room", "A 7")),
				arguments("{#createCI_1.rs.body.$.names}", List.of("eth0", "eth1")),
				arguments("{#createCI_1.rs.body.$.ports[0].name}", "eth0"),
				arguments("{#createCI_1.rs.body.$.ports[1].name}", null));
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("bodiesInFull")
	void answerGivesTheFullBodyWhenTheReferenceHasOnlyTheRootOfThePath(ReceivedResponse response, Object expected) {
		RunFixture run = run("{#getCI_1.rs.body.$}").nodeEnds("getCI_1", response);

		assertEquals(new Value(expected, false), run.ask("{#getCI_1.rs.body.$}"));
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("bodiesInFull")
	void answerGivesTheFullBodyWhenTheReferenceHasNoPath(ReceivedResponse response, Object expected) {
		RunFixture run = run("{#getCI_1.rs.body}").nodeEnds("getCI_1", response);

		assertEquals(new Value(expected, false), run.ask("{#getCI_1.rs.body}"));
	}

	static Stream<Arguments> bodiesInFull() {
		return Stream.of(arguments(json("{\"title\": \"Router\"}"), Map.of("title", "Router")),
				arguments(json("null"), null),
				arguments(ResponseFixture.ofType("application/xml", "<ci>4711</ci>"), "<ci>4711</ci>"),
				arguments(json("{\"title\": "), "{\"title\": "));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("references")
	void answerGivesAListWhenThePathHasAWildcard(String reference, List<String> expected) {
		RunFixture run = run(reference).nodeEnds("getCI_1",
				json("{\"ports\": [{\"name\": \"eth0\"}, {\"name\": \"eth1\"}]}"));

		assertEquals(new Value(expected, false), run.ask(reference));
	}

	static Stream<Arguments> references() {
		return Stream.of(arguments("{#getCI_1.rs.body.$.ports[*].name}", List.of("eth0", "eth1")),
				arguments("{#getCI_1.rs.body.$..name}", List.of("eth0", "eth1")),
				arguments("{#getCI_1.rs.body.$.ports[*].unknown}", List.of()),
				arguments("{#getCI_1.rs.body.$.tickets[*].name}", List.of()));
	}

	@Test
	void answerGivesTheValuesOfTheNodeInTheReferenceWhenTwoNodesHaveAResponse() {
		RunFixture run = run("{#getCI_1.rs.body.$.title}", "{#getCI_2.rs.body.$.title}")
			.nodeEnds("getCI_1", json("{\"title\": \"Router\"}"))
			.nodeEnds("getCI_2", json("{\"title\": \"Switch\"}"));

		assertAll(() -> assertEquals(new Value("Router", false), run.ask("{#getCI_1.rs.body.$.title}")),
				() -> assertEquals(new Value("Switch", false), run.ask("{#getCI_2.rs.body.$.title}")));
	}

	/** Another node of the run has a response, but the answer is about the node in the reference. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#skipped_1.rs.status}", "{#skipped_1.rs.header.$.Location}", "{#skipped_1.rs.body.$}",
			"{#skipped_1.rs.body.$.id}", "{#skipped_1.rs.body.$..id}" })
	void answerGivesNotExecutedWhenTheNodeDidNotExecute(String reference) {
		RunFixture run = run(reference).nodeEnds("createCI_1", json("{\"id\": 4711}"));

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(reference));
	}

	/** Another node of the run has a response, but the answer is about the script in the reference. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#script_1.result}", "{#script_1.result.$}", "{#script_1.result.$.id}",
			"{#script_1.result.$.id?}", "{#script_1.result.$..id}" })
	void answerGivesNotExecutedWhenTheScriptDidNotExecute(String reference) {
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS, Map.of("reader_1", List.of(reference)))
			.nodeEnds("getCIs_1", json("{\"id\": 4711}"))
			.readsEnd("script_1");

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#createCI_1.rs.status}", "{#createCI_1.rs.header.$.Location}",
			"{#createCI_1.rs.body.$.id}" })
	void answerGivesNotExecutedWhenTheNodeGotNoResponse(String reference) {
		RunFixture run = run(reference).nodeEndsWithoutResponse("createCI_1");

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#deleteCI_1.rs.body.$}", "{#deleteCI_1.rs.body.$.id}" })
	void answerGivesNoPartWhenTheResponseHasNoBody(String reference) {
		RunFixture run = run(reference, "{#deleteCI_1.rs.status}").nodeEnds("deleteCI_1",
				ResponseFixture.withoutBody());

		assertAll(() -> assertEquals(new Missing(MissingReason.NO_PART), run.ask(reference)),
				() -> assertNumber("204", run.ask("{#deleteCI_1.rs.status}")));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', value = { "application/xml | <ci><id>4711</id></ci>", "text/plain | {\"id\": 4711}",
			"application/json | {\"id\": 4711" })
	void answerGivesNotReadableWhenAPathReadsABodyThatIsAText(String contentType, String body) {
		RunFixture run = run("{#getCI_1.rs.body.$.id}").nodeEnds("getCI_1",
				ResponseFixture.ofType(contentType, body));

		assertEquals(new Missing(MissingReason.NOT_READABLE), run.ask("{#getCI_1.rs.body.$.id}"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#getCI_1.rs.body.$.unknown}", "{#getCI_1.rs.body.$.title.id}",
			"{#getCI_1.rs.body.$.id.x}", "{#getCI_1.rs.header.$.Location}", "{#getCI_1.rs.header.$.cookies}" })
	void answerGivesNoPlaceWhenThePathFindsNoPlace(String reference) {
		RunFixture run = run(reference).nodeEnds("getCI_1",
				json("{\"id\": 4711, \"title\": \"Router\", \"names\": [\"eth0\", \"eth1\"]}"));

		assertEquals(new Missing(MissingReason.NO_PLACE), run.ask(reference));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{token}", "{#createCI_1.rs.status}", "{##" })
	void answerGivesTheSameTextWhenATextOfTheBodyLooksLikeAPlaceholderOrAReference(String text) {
		RunFixture run = run("{#createCI_1.rs.body.$.title}").nodeEnds("createCI_1",
				json("{\"title\": \"" + text + "\"}"));

		assertEquals(new Value(text, false), run.ask("{#createCI_1.rs.body.$.title}"));
	}

	@Test
	void nodeEndedThrowsIllegalStateExceptionAndKeepsTheResponseWhenTheNodeHasAResponse() {
		String second = "Second-" + UUID.randomUUID();
		RunFixture run = run("{#createCI_1.rs.body.$.title}").nodeEnds("createCI_1",
				json("{\"title\": \"Router\"}"));

		IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> run.nodeEnds("createCI_1", json("{\"title\": \"" + second + "\"}")));

		assertAll(() -> assertEquals(new Value("Router", false), run.ask("{#createCI_1.rs.body.$.title}")),
				() -> assertFalse(String.valueOf(refused.getMessage()).contains(second), refused.getMessage()));
	}

	@Test
	void nodeEndedThrowsIllegalStateExceptionAndKeepsTheResultWhenTheNodeGotNoResponse() {
		RunFixture run = run("{#createCI_1.rs.body.$.id}").nodeEndsWithoutResponse("createCI_1");

		assertThrows(IllegalStateException.class, () -> run.nodeEnds("createCI_1", json("{\"id\": 4711}")));

		assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("{#createCI_1.rs.body.$.id}"));
	}

	@Test
	void nodeEndedWithoutResponseThrowsIllegalStateExceptionAndKeepsTheResponseWhenTheNodeHasAResponse() {
		RunFixture run = run("{#createCI_1.rs.body.$.title}").nodeEnds("createCI_1",
				json("{\"title\": \"Router\"}"));

		assertThrows(IllegalStateException.class, () -> run.nodeEndsWithoutResponse("createCI_1"));

		assertEquals(new Value("Router", false), run.ask("{#createCI_1.rs.body.$.title}"));
	}

	@Test
	void toStringShowsNoValueWhenTheAnswerHasAValue() {
		String credential = "Credential-" + UUID.randomUUID();

		assertAll(() -> assertFalse(new Value(credential, false).toString().contains(credential)),
				() -> assertFalse(new Value(List.of(credential), true).toString().contains(credential)));
	}

	/** @return a run whose last node has the references */
	private static RunFixture run(String... references) {
		return RunFixture.start(THREADS, DEFAULT_LIMITS, references);
	}

	private static void assertNumber(String expected, ValueAnswer answer) {
		Value value = assertInstanceOf(Value.class, answer);
		assertAll(() -> assertSameDigits(expected, value.value()), () -> assertFalse(value.secret()));
	}

}
