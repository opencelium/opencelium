package io.opencelium.execution.data;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertValue;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.textOfListsInEachOther;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.RunFixture.ORDER_WITH_SCRIPTS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A later node reads the result of a script node as a JSON body:
 * <ul>
 * <li>A reference without a path gives the full result, with its JSON type. A reference with a path gives a part of it. In
 * a LOOP, a node reads the result of its own round.</li>
 * <li>The run reads no reference and no placeholder in a result.</li>
 * <li>A result above a limit of a body is an error only for a node that reads it.</li>
 * <li>The run keeps only the values that a later node reads. The end of the script node also ends its own reads. A second
 * end is an error of the engine, and the first result stays.</li>
 * </ul>
 * The tests use the order {@link RunFixture#ORDER_WITH_SCRIPTS}.
 */
class ExecutionDataScriptTest {

	private static final String RESULT = "{#script_1.result}";

	private static final String OPEN = "{#script_1.result.$.open}";

	private static final PathLimits ONE_MB = new PathLimits(1, 5, 1000);

	@AutoClose
	private static final EvaluationThreads THREADS = new EvaluationThreads();

	/** Each argument: the reference, and the compact JSON text of its value. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(quoteCharacter = '\'', delimiter = '|', value = { "{#script_1.result.$.open} | 3",
			"{#script_1.result.$.ids} | [\"9007199254740993\",9007199254740991]",
			"{#script_1.result.$.ids[1]} | 9007199254740991", "{#script_1.result.$.teams[*].name} | [\"blue\",\"red\"]",
			"{#script_1.result.$.teams[?(@.id == 2)].name} | [\"red\"]", "{#script_1.result.$.nothing} | null" })
	void answerGivesAPartOfTheResultWhenTheReferenceHasAPath(String reference, String value) {
		RunFixture run = start(reference).scriptEnds("script_1", """
				{ "open": 3, "ids": [ "9007199254740993", 9007199254740991 ], "nothing": null,
				  "teams": [ { "id": 1, "name": "blue" }, { "id": 2, "name": "red" } ] }""");

		assertValue(value, run.ask(reference));
	}

	/** A text can look like a reference or a placeholder, but it is only a value. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(quoteCharacter = '\'', delimiter = '|', value = { "5", "\"open\"", "\"\"", "true", "null", "[]", "[1,[2]]",
			"{\"open\":3}", "\"{#getCIs_1.rs.body.$.id} {token} :id\"" })
	void answerGivesTheFullResultWithItsJsonTypeWhenTheReferenceHasNoPath(String result) {
		assertValue(result, start(RESULT).scriptEnds("script_1", result).ask(RESULT));
	}

	@Test
	void answerGivesNoPlaceWhenTheResultHasNoSuchPart() {
		assertEquals(new Missing(MissingReason.NO_PLACE),
				start(OPEN).scriptEnds("script_1", "{ \"closed\": 3 }").ask(OPEN));
	}

	@Test
	void answerGivesTheResultOfTheSameRoundWhenTheScriptNodeIsInALoop() {
		String id = "{#script_2.result.$.id}";
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS, Map.of("closeCI_1", List.of(id)))
			.loopStarts("loop_1", List.of(), "[ 1, 2 ]")
			.scriptEnds("script_2", List.of(1), "{ \"id\": 4712 }")
			.scriptEnds("script_2", List.of(0), "{ \"id\": 4711 }");

		assertAll(() -> assertValue("4711", run.ask("closeCI_1", List.of(0), id)),
				() -> assertValue("4712", run.ask("closeCI_1", List.of(1), id)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("resultsAboveALimit")
	void answerNamesTheLimitWhenTheResultIsAboveALimitOfABody(ExceededLimit limit, String result) {
		RunFixture run = start(RESULT).scriptEnds("script_1", result);

		assertEquals(new AboveLimit(limit), run.ask(RESULT));
	}

	/** The result is above the limit, but no node reads it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("resultsAboveALimit")
	void scriptEndedKeepsNothingAndGivesNoErrorWhenNoNodeReadsTheResult(ExceededLimit limit, String result) {
		RunFixture run = start("{#getCIs_1.rs.body.$.id}").scriptEnds("script_1", result);

		assertEquals(Set.of(), run.data().keptValues());
	}

	static Stream<Arguments> resultsAboveALimit() {
		return Stream.of(arguments(ExceededLimit.LEVELS, textOfListsInEachOther(1001)),
				arguments(ExceededLimit.RESPONSE_SIZE, "\"" + "x".repeat(MB) + "\""));
	}

	@Test
	void scriptEndedKeepsOnlyThePartThatALaterNodeReadsUntilItsReadsEnd() {
		RunFixture run = start(OPEN).scriptEnds("script_1", "{ \"open\": 3, \"title\": \"Printer\" }");
		assertEquals(Set.of("3"), run.data().keptValues());

		run.readsEnd("reader_1");

		assertEquals(Set.of(), run.data().keptValues());
	}

	@Test
	void scriptEndedEndsTheReadsOfTheScriptNodeWhenItIsTheOnlyReaderOfAValue() {
		RunFixture run = RunFixture
			.start(THREADS, DEFAULT_LIMITS, ORDER_WITH_SCRIPTS, Map.of("script_1", List.of("{#getCIs_1.rs.body.$.id}")))
			.nodeEnds("getCIs_1", json("{ \"id\": 4711 }"));
		assertEquals(Set.of("4711"), run.data().keptValues());

		run.scriptEnds("script_1", "5");

		assertEquals(Set.of(), run.data().keptValues());
	}

	@Test
	void scriptEndedThrowsIllegalStateExceptionAndKeepsTheFirstResultWhenTheNodeEndsASecondTime() {
		RunFixture run = start(OPEN).scriptEnds("script_1", "{ \"open\": 3 }");

		assertThrowsExactly(IllegalStateException.class, () -> run.scriptEnds("script_1", "{ \"open\": 4 }"));

		assertValue("3", run.ask(OPEN));
	}

	/** @return a run with a limit of 1 MB for a body, in which the last node has the reference */
	private static RunFixture start(String reference) {
		return RunFixture.start(THREADS, ONE_MB, ORDER_WITH_SCRIPTS, Map.of("reader_1", List.of(reference)));
	}

}
