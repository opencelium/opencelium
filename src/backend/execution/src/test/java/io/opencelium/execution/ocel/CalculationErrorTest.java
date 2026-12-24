package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMissing;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.items;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An error of a calculation has its kind, its position and a message, and a missing value also has the reason of the run.
 * The position is the start of the reference, the placeholder, the operator or the list with the error. For a value that
 * a condition or the items of a LOOP cannot have, it is 0.
 * <p>
 * An error of the run, for example a value above a limit, is no missing value, so no operator hides it. An exception of
 * the run is an error of the engine or the end of a cancelled node, and it passes through the calculation.
 * <p>
 * The message is a full sentence with the cause. It shows no value of the run and no quoted text of the expression.
 */
class CalculationErrorTest {

	private final FakeRunValues values = new FakeRunValues().withMissing("{#global.none}", MissingReason.NO_VARIABLE)
		.withValue("{#global.user}", JsonFixture.valueOf("{\"name\": \"Anna\"}"))
		.withValue("{#global.yes}", true)
		.withValue("{#global.tags}", null)
		.withValue("{#global.list}", JsonFixture.valueOf("[\"a\", null, {\"id\": 1}]"));

	@ParameterizedTest(name = "{0}")
	@EnumSource(MissingReason.class)
	void valueGivesTheReasonOfTheRunWhenAValueIsMissing(MissingReason reason) {
		FakeRunValues missing = new FakeRunValues().withMissing("{#getUser_1.rs.body.$.email}", reason);

		assertMissing(reason, 0, value("{#getUser_1.rs.body.$.email}", missing));
		assertMissing(reason, 8, value("true && {#getUser_1.rs.body.$.email}", missing));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.none}                                    ; 0
			`  {#global.none}`                                ; 2
			({#global.none})                                  ; 1
			!{#global.none}                                   ; 1
			{#global.none} && true                            ; 0
			true && {#global.none}                            ; 8
			{#global.none} || true                            ; 0
			false || {#global.none}                           ; 9
			['\uD83D\uDE00', {#global.none}]                  ; 7
			{#global.yes} && {#global.none} && {#global.none} ; 17
			""")
	void valueGivesTheStartOfTheReferenceWhenItsValueIsMissing(String expression, int position) {
		assertMissing(MissingReason.NO_VARIABLE, position, value(expression, values));
	}

	/** In the run, no item has a value. */
	@Test
	void valueGivesTheStartOfThePlaceholderWhenItsValueIsMissing() {
		assertMissing(MissingReason.NO_ITEM, 0, value("{url}", values));
		assertMissing(MissingReason.NO_ITEM, 9, value("false || {url}", values));
	}

	@Test
	void conditionAndItemsGiveTheErrorOfAMissingValueWhenTheirValueIsMissing() {
		assertMissing(MissingReason.NO_VARIABLE, 0, condition("{#global.none}", values));
		assertMissing(MissingReason.NO_VARIABLE, 0, items("{#global.none}", values));
		assertMissing(MissingReason.NO_VARIABLE, 12, items("null orElse {#global.none}", values));
	}

	/** The operators accept no other form of a truth value: the text {@code 'true'} and the number 1 are not one. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			!'open'                   ; 0  ; !   ; text
			!'true'                   ; 0  ; !   ; text
			true && !5                ; 8  ; !   ; number
			!['a']                    ; 0  ; !   ; list
			!{#global.user}           ; 0  ; !   ; object
			!null                     ; 0  ; !   ; null
			'open' && true            ; 7  ; &&  ; text
			true && 1                 ; 5  ; &&  ; number
			{#global.user} && true    ; 15 ; &&  ; object
			true && {#global.tags}    ; 5  ; &&  ; null
			true && true && []        ; 13 ; &&  ; list
			'false' || true           ; 8  ; ||  ; text
			false || 0                ; 6  ; ||  ; number
			false || {#global.user}   ; 6  ; ||  ; object
			false || [true]           ; 6  ; ||  ; list
			(true && 5) || true       ; 6  ; &&  ; number
			""")
	void valueGivesTheOperatorAndTheTypeWhenAnOperatorDoesNotAcceptTheType(String expression, int position,
			String operator, String type) {
		CalculationResult<Object> result = value(expression, values);

		assertFailed(CalculationError.WRONG_TYPE, position, result);
		String message = messageOf(result);
		assertAll(() -> assertTrue(message.contains(operator), () -> "the operator is not in: " + message),
				() -> assertTrue(message.contains(type), () -> "the type is not in: " + message));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "'open'", "'true'", "''", "1", "0", "null", "[true]", "[]", "{#global.user}",
			"{#global.tags}", "{#global.none} orElse 'none'", "(((5)))" })
	void conditionGivesTheErrorOfTheResultWhenTheValueIsNoTruthValue(String expression) {
		assertFailed(CalculationError.WRONG_RESULT, 0, condition(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.user}", "'a'", "''", "'[1]'", "1", "true", "false", "{#global.none} orElse 5",
			"{#global.list} exists" })
	void itemsGivesTheErrorOfTheResultWhenTheValueIsNoListAndNotNull(String expression) {
		assertFailed(CalculationError.WRONG_RESULT, 0, items(expression, values));
	}

	/** For the value {@code null}, the LOOP has 0 rounds. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.list}                    ; ["a",null,{"id":1}]
			[1, null, {#global.yes}]          ; [1,null,true]
			[]                                ; []
			{#global.none} orElse ['a']       ; ["a"]
			{#global.tags}                    ; []
			null                              ; []
			""")
	void itemsGivesTheElementOfEachRoundWhenTheValueIsAListOrNull(String expression, String json) {
		assertCalculated(json, items(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'open'                       ; "open"
			5                            ; 5
			null                         ; null
			true                         ; true
			[1, ['a'], null, false]      ; [1,["a"],null,false]
			{#global.user}               ; {"name":"Anna"}
			{#global.list}               ; ["a",null,{"id":1}]
			[{#global.user}]             ; [{"name":"Anna"}]
			""")
	void valueGivesTheJsonValueWhenAFieldAcceptsEachValue(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The reference reads a part of a request with a secret, or its path goes above a limit. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#call_1.rq.body.$.id}                              ; 0
			{#call_1.rq.body.$.id} orElse 'none'                ; 0
			null orElse {#call_1.rq.body.$.id} orElse 'none'    ; 12
			{#call_1.rq.body.$.id} exists                       ; 0
			{#call_1.rq.body.$.id} !exists                      ; 0
			({#call_1.rq.body.$.id}) empty                      ; 1
			true && {#call_1.rq.body.$.id}                      ; 8
			[1, {#call_1.rq.body.$.id}]                         ; 4
			""")
	void valueGivesTheErrorOfTheRunAtTheReferenceWhenAnOperatorAcceptsAMissingValue(String expression, int position) {
		assertFailed(CalculationError.SECRET_IN_REQUEST, position,
				value(expression, withAnswer(new ValueAnswer.SecretInRequest())));
		assertFailed(CalculationError.ABOVE_LIMIT, position,
				value(expression, withAnswer(new ValueAnswer.AboveLimit(ExceededLimit.TIME))));
	}

	@Test
	void valueGivesTheErrorOfTheRunWhenTheReferenceHasAQuestionMark() {
		String reference = "{#call_1.rq.body.$.id?}";

		assertFailed(CalculationError.SECRET_IN_REQUEST, 0,
				value(reference, new FakeRunValues().withAnswer(reference, new ValueAnswer.SecretInRequest())));
		assertFailed(CalculationError.ABOVE_LIMIT, 0, value(reference,
				new FakeRunValues().withAnswer(reference, new ValueAnswer.AboveLimit(ExceededLimit.MEMORY))));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(ExceededLimit.class)
	void valueNamesTheLimitInTheMessageWhenTheRunGoesAboveALimit(ExceededLimit limit) {
		FakeRunValues aboveTheLimit = withAnswer(new ValueAnswer.AboveLimit(limit));

		String message = messageOf(value("{#call_1.rq.body.$.id}", aboveTheLimit));

		assertTrue(wordsOf(limit).stream().anyMatch(message.toLowerCase(Locale.ROOT)::contains),
				() -> "none of the words " + wordsOf(limit) + " is in: " + message);
	}

	/**
	 * Without a {@code default} branch, a new limit without its words does not compile.
	 *
	 * @return the words, or their starts, of which 1 is sufficient to name the limit
	 */
	private static List<String> wordsOf(ExceededLimit limit) {
		return switch (limit) {
			case RESPONSE_SIZE -> List.of("size", "large");
			case LEVELS -> List.of("level");
			case DIGITS -> List.of("digit");
			case TIME -> List.of("time", "second");
			case MEMORY -> List.of("memory");
			case COMPARISON -> List.of("filter", "compar");
		};
	}

	/** The fake has no answer for the reference, as a run whose start did not name it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.other}", "{#global.other} orElse 'none'", "{#global.other} exists",
			"{#global.other} empty", "true && {#global.other}" })
	void valueLetsAnErrorOfTheEnginePassWhenTheRunDoesNotKnowTheReference(String expression) {
		assertThrowsExactly(IllegalStateException.class, () -> value(expression, values));
	}

	@Test
	void eachCalculationLetsTheCancellationPassWhenTheNodeIsCancelled() {
		CancellationException cancelled = new CancellationException();
		RunValues ofACancelledNode = _ -> {
			throw cancelled;
		};

		assertAll(
				() -> assertSame(cancelled, assertThrowsExactly(CancellationException.class,
						() -> value("{#global.name} orElse 'none'", ofACancelledNode))),
				() -> assertSame(cancelled, assertThrowsExactly(CancellationException.class,
						() -> condition("{#global.name} exists", ofACancelledNode))),
				() -> assertSame(cancelled, assertThrowsExactly(CancellationException.class,
						() -> items("{#global.name}", ofACancelledNode))));
	}

	/** MARKER and 8412750936 are in a quoted text, in a number, or in the value of a reference. */
	@ParameterizedTest(name = "{1}")
	@MethodSource("expressionsWithAnError")
	void messageIsASentenceWithoutAValueWhenTheCalculationGivesAnError(
			BiFunction<String, RunValues, CalculationResult<?>> calculation, String expression) {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		FakeRunValues markers = new FakeRunValues().withValue("{#global.text}", marker)
			.withValue("{#global.number}", 8412750936L)
			.withValue("{#global.object}", JsonFixture.valueOf("{\"" + marker + "\": \"" + marker + "\"}"))
			.withMissing("{#global.none}", MissingReason.NO_VARIABLE)
			.withAnswer("{#call_1.rq.body.$.id}", new ValueAnswer.SecretInRequest())
			.withAnswer("{#call_1.rs.body.$.id}", new ValueAnswer.AboveLimit(ExceededLimit.DIGITS));

		CalculationResult<?> result = calculation.apply(expression.replace("MARKER", marker), markers);

		String message = messageOf(result);
		assertAll(() -> assertTrue(message.matches("\\p{Lu}.*\\."), () -> "no full sentence: " + message),
				() -> assertFalse(message.contains(marker), "the message has the text"),
				() -> assertFalse(message.contains("8412750936"), "the message has the number"),
				() -> assertFalse(result.toString().contains(marker), "the text form has the text"),
				() -> assertFalse(result.toString().contains("8412750936"), "the text form has the number"));
	}

	static Stream<Arguments> expressionsWithAnError() {
		BiFunction<String, RunValues, CalculationResult<?>> value = CalculationFixture::value;
		BiFunction<String, RunValues, CalculationResult<?>> condition = CalculationFixture::condition;
		BiFunction<String, RunValues, CalculationResult<?>> items = CalculationFixture::items;
		return Stream.of(arguments(value, "!'MARKER'"), arguments(value, "'MARKER' && true"),
				arguments(value, "false || ['MARKER']"), arguments(value, "!8412750936"),
				arguments(value, "!{#global.text}"), arguments(value, "!{#global.number}"),
				arguments(value, "{#global.object} && true"), arguments(value, "['MARKER', {#global.none}]"),
				arguments(value, "null orElse {#global.none}"), arguments(value, "['MARKER', {url}]"),
				arguments(value, "['MARKER', {#call_1.rq.body.$.id}]"),
				arguments(value, "['MARKER', {#call_1.rs.body.$.id}]"), arguments(condition, "'MARKER'"),
				arguments(condition, "8412750936"), arguments(condition, "{#global.text}"),
				arguments(condition, "{#global.object}"), arguments(items, "'MARKER'"),
				arguments(items, "{#global.number}"), arguments(items, "{#global.object}"));
	}

	/** An exception or a log line can show a result. */
	@Test
	void theTextFormOfAResultShowsNoValueWhenTheCalculationGivesAValue() {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		FakeRunValues markers = new FakeRunValues().withValue("{#global.text}", marker);

		assertAll(() -> assertFalse(value("{#global.text}", markers).toString().contains(marker), "a text"),
				() -> assertFalse(value("['" + marker + "']", markers).toString().contains(marker), "a list"),
				() -> assertFalse(items("[{#global.text}]", markers).toString().contains(marker), "the items"));
	}

	private static FakeRunValues withAnswer(ValueAnswer answer) {
		return new FakeRunValues().withAnswer("{#call_1.rq.body.$.id}", answer);
	}

	private static String messageOf(CalculationResult<?> result) {
		return assertInstanceOf(Failed.class, result).message();
	}

}
