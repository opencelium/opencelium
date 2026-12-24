package io.opencelium.execution.ocel;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMissing;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code !} gives the opposite of a truth value, {@code &&} is {@code true} when its 2 sides are {@code true}, and
 * {@code ||} is {@code true} when 1 side is {@code true}. The 3 operators accept only {@code true} and {@code false}, so
 * {@code null} is an error at the operator.
 * <p>
 * A calculation goes from left to right, stops at the first error, and asks the run for a value only when it must have
 * it. {@code false} before {@code &&}, {@code true} before {@code ||} and a value before {@code orElse} give the result
 * alone, so an error of the right side has no effect.
 * <p>
 * In the run of these tests, <code>{#global.yes}</code> is {@code true}, <code>{#global.no}</code> is {@code false},
 * <code>{#global.tags}</code> is {@code null}, <code>{#global.none}</code> is missing, and <code>{#global.large}</code>
 * is above a limit.
 */
class CalculationLogicTest {

	private final FakeRunValues values = new FakeRunValues().withValue("{#global.yes}", true)
		.withValue("{#global.no}", false)
		.withValue("{#global.name}", "Anna")
		.withValue("{#global.tags}", null)
		.withMissing("{#global.none}", MissingReason.NO_VARIABLE)
		.withAnswer("{#global.large}", new ValueAnswer.AboveLimit(ExceededLimit.RESPONSE_SIZE));

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			true                                ; true
			false                               ; false
			!true                               ; false
			!false                              ; true
			!(!true)                            ; true
			true && true                        ; true
			true && false                       ; false
			false && true                       ; false
			false && false                      ; false
			true || true                        ; true
			true || false                       ; true
			false || true                       ; true
			false || false                      ; false
			true && true && true                ; true
			true && true && false               ; false
			false || false || true              ; true
			false || false || false             ; false
			true || false && false              ; true
			(true || false) && false            ; false
			false || true && true               ; true
			!false && true                      ; true
			!(false && true)                    ; true
			{#global.yes}                       ; true
			!{#global.yes}                      ; false
			{#global.yes} && !{#global.no}      ; true
			{#global.no} || {#global.yes}       ; true
			{#global.tags} empty && true        ; true
			{#global.none} orElse false || true ; true
			""")
	void conditionGivesTheTruthValueWhenEachSideIsATruthValue(String expression, String json) {
		assertCalculated(json, condition(expression, values));
	}

	/** In a chain, the operator before a value reads it as its right side; the first operator also reads its left side. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			!null                              ; 0
			!{#global.tags}                    ; 0
			true && !null                      ; 8
			null && true                       ; 5
			{#global.tags} && true             ; 15
			true && null                       ; 5
			true && {#global.tags}             ; 5
			null || true                       ; 5
			false || null                      ; 6
			false || {#global.tags}            ; 6
			null && true && true               ; 5
			true && null && true               ; 5
			true && true && null               ; 13
			false || null || true              ; 6
			false || false || null             ; 15
			""")
	void conditionGivesTheErrorOfTheTypeAtTheOperatorWhenASideIsNull(String expression, int position) {
		assertFailed(CalculationError.WRONG_TYPE, position, condition(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			false && {#global.yes}                       ; false
			false && {#global.none}                      ; false
			false && {#global.large}                     ; false
			false && {url}                               ; false
			false && ({#global.yes} && {#global.no})     ; false
			true && false && {#global.none}              ; false
			false && {#global.none} && {#global.large}   ; false
			true || {#global.no}                         ; true
			true || {#global.none}                       ; true
			true || {#global.large}                      ; true
			false || true || {#global.none}              ; true
			true || {#global.none} || {#global.large}    ; true
			'a' orElse {#global.name}                    ; "a"
			'a' orElse {#global.none}                    ; "a"
			'a' orElse {#global.large}                   ; "a"
			null orElse 'a' orElse {#global.large}       ; "a"
			""")
	void valueAsksForNoValueOfTheRightSideWhenTheLeftSideGivesTheResult(String expression, String json) {
		assertCalculated(json, value(expression, values));
		assertEquals(List.of(), values.questions());
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			false && 'a'        ; false
			false && !5         ; false
			false && null       ; false
			true || 'a'         ; true
			true || !null       ; true
			""")
	void conditionGivesTheResultOfTheLeftSideWhenTheRightSideHasAWrongType(String expression, String json) {
		assertCalculated(json, condition(expression, values));
	}

	@Test
	void valueAsksFromLeftToRightAndOnlyUpToTheResultWhenAnExpressionHasSeveralReferences() {
		assertAll(
				() -> assertQuestions("{#global.yes} && {#global.no} && {#global.none}", "{#global.yes}",
						"{#global.no}"),
				() -> assertQuestions("{#global.no} || {#global.yes} || {#global.none}", "{#global.no}",
						"{#global.yes}"),
				() -> assertQuestions("{#global.none} orElse {#global.tags} orElse {#global.name} orElse {#global.large}",
						"{#global.none}", "{#global.tags}", "{#global.name}"),
				() -> assertQuestions("{url} exists || {#global.name} exists", "{url}", "{#global.name}"),
				() -> assertQuestions("[{#global.yes}, {url} orElse {#global.name}]", "{#global.yes}", "{url}",
						"{#global.name}"));
	}

	@Test
	void valueAsksForNoValueAfterTheFirstErrorWhenAnExpressionHasSeveralReferences() {
		assertMissing(MissingReason.NO_VARIABLE, 17, value("{#global.yes} && {#global.none} && {#global.no}", values));
		assertEquals(List.of("{#global.yes}", "{#global.none}"), values.questions());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "'a' && {#global.yes}", "5 || {#global.yes}", "[!'a', {#global.yes}]" })
	void valueAsksForNoValueWhenAWrongTypeIsBeforeTheReference(String expression) {
		assertEquals(CalculationError.WRONG_TYPE, errorOf(value(expression, values)));
		assertEquals(List.of(), values.questions());
	}

	/**
	 * The engine calculates on the virtual thread of the node. An expression has 50 parts or less in each other, and here
	 * each of them has an operator of each level. This is the deepest tree of these operators, and it fits on the stack.
	 */
	@Test
	void valueGivesTheResultOnAVirtualThreadWhenTheExpressionHasTheDeepestTree() throws Exception {
		String deepest = "[false || true && null orElse ".repeat(50) + "null" + " !exists]".repeat(50);

		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			assertCalculated("[false]", nodes.submit(() -> value(deepest, values)).get());
		}
	}

	/** Each expression gets values of its own, so the questions of another one do not count. */
	private static void assertQuestions(String expression, String... questions) {
		CalculationLogicTest run = new CalculationLogicTest();
		value(expression, run.values);
		assertEquals(List.of(questions), run.values.questions());
	}

	/** @return the kind of the error; {@code null} for a value */
	private static CalculationError errorOf(CalculationResult<?> result) {
		return result instanceof CalculationResult.Failed<?> failed ? failed.error() : null;
	}

}
