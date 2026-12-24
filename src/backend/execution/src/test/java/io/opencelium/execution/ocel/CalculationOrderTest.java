package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMissing;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * {@code <}, {@code <=}, {@code >} and {@code >=} always compare 2 numbers. A text with the JSON form of a number is that
 * number, also when the 2 sides are texts. The numbers are exact. {@code null} is an error at the operator.
 */
class CalculationOrderTest {

	private final FakeRunValues values = new FakeRunValues().withValue("{#global.limit}", 50)
		.withValue("{#global.tags}", null)
		.withValue("{#global.huge}", new BigDecimal("1e999999999"))
		.withValue("{#global.hugeText}", "10e999999998")
		.withValue("{#global.tiny}", new BigDecimal("1e-999999999"));

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			1                              ; 2
			-1                             ; 0
			-2                             ; -1
			9.99                           ; 10
			999.9                          ; 1e3
			'5'                            ; '10'
			5                              ; '10'
			'5'                            ; 10
			'-10'                          ; '-9'
			'9e2'                          ; '1E+3'
			12345678901234567890           ; 12345678901234567891
			'12345678901234567890'         ; '12345678901234567891'
			0.12345678901234567890         ; 0.12345678901234567891
			{#global.limit}                ; 50.5
			""")
	void valueGivesTheOrderWhenTheLeftNumberIsSmaller(String smaller, String larger) {
		assertAll(() -> assertCalculated("true", value(smaller + " < " + larger, values)),
				() -> assertCalculated("true", value(smaller + " <= " + larger, values)),
				() -> assertCalculated("false", value(smaller + " > " + larger, values)),
				() -> assertCalculated("false", value(smaller + " >= " + larger, values)),
				() -> assertCalculated("false", value(larger + " < " + smaller, values)),
				() -> assertCalculated("false", value(larger + " <= " + smaller, values)),
				() -> assertCalculated("true", value(larger + " > " + smaller, values)),
				() -> assertCalculated("true", value(larger + " >= " + smaller, values)));
	}

	/** The texts {@code '5'} and {@code '5.0'} are different for {@code ==}, but these operators read 2 numbers. */
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			5                              ; 5
			5                              ; 5.0
			0                              ; -0
			'5'                            ; '5.0'
			100                            ; '1e2'
			12345678901234567890           ; '12345678901234567890.0'
			{#global.limit}                ; '50'
			""")
	void valueGivesTheOrderWhenTheNumbersAreEqual(String left, String right) {
		assertAll(() -> assertCalculated("false", value(left + " < " + right, values)),
				() -> assertCalculated("true", value(left + " <= " + right, values)),
				() -> assertCalculated("false", value(left + " > " + right, values)),
				() -> assertCalculated("true", value(left + " >= " + right, values)));
	}

	/** Such a number has 1 digit in the response of an API, and all its digits can fill the memory. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.huge} > 5                     ; true
			{#global.huge} == 5                    ; false
			5 < {#global.hugeText}                 ; true
			{#global.huge} == {#global.hugeText}   ; true
			{#global.huge} <= {#global.hugeText}   ; true
			{#global.tiny} > 0                     ; true
			{#global.tiny} == 0                    ; false
			{#global.tiny} < {#global.huge}        ; true
			""")
	void valueComparesTheNumbersWhenAnExponentIsVeryLarge(String expression, String json) {
		assertTimeoutPreemptively(Duration.ofSeconds(30), () -> assertCalculated(json, value(expression, values)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<", "<=", ">", ">=" })
	void valueGivesTheErrorOfTheTypeAtTheOperatorWhenASideIsNull(String operator) {
		assertAll(() -> assertFailed(CalculationError.WRONG_TYPE, 5, value("null " + operator + " 5", values)),
				() -> assertFailed(CalculationError.WRONG_TYPE, 2, value("5 " + operator + " null", values)),
				() -> assertFailed(CalculationError.WRONG_TYPE, 5, value("null " + operator + " null", values)),
				() -> assertFailed(CalculationError.WRONG_TYPE, 15,
						value("{#global.tags} " + operator + " 5", values)),
				() -> assertFailed(CalculationError.WRONG_TYPE, 2,
						value("5 " + operator + " {#global.tags}", values)));
	}

	/** The error of the left side is the first one, so the calculation does not need the right side. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			null < {#global.limit}         ; WRONG_TYPE      ; 5
			[5] >= {#global.limit}         ; WRONG_TYPE      ; 4
			'abc' <= {#global.limit}       ; INCORRECT_VALUE ; 6
			'abc' > null                   ; INCORRECT_VALUE ; 6
			""")
	void valueAsksForNoValueOfTheRightSideWhenTheLeftSideIsNoNumber(String expression, CalculationError error,
			int position) {
		assertFailed(error, position, value(expression, values));
		assertEquals(List.of(), values.questions());
	}

	/** The tickets of a LOOP: an open one with its priority, a closed one, and an open one without a priority. */
	@Test
	void conditionGivesTheResultOfEachTicketWhenItComparesTheStateAndThePriority() {
		String expression = "{#loop_1.item.$.state} == 'open' && {#loop_1.item.$.priority} > 3";
		FakeRunValues open = new FakeRunValues().withValue("{#loop_1.item.$.state}", "open")
			.withValue("{#loop_1.item.$.priority}", 5);
		FakeRunValues closed = new FakeRunValues().withValue("{#loop_1.item.$.state}", "closed")
			.withMissing("{#loop_1.item.$.priority}", MissingReason.NO_PLACE);
		FakeRunValues withoutPriority = new FakeRunValues().withValue("{#loop_1.item.$.state}", "open")
			.withMissing("{#loop_1.item.$.priority}", MissingReason.NO_PLACE);

		assertCalculated("true", condition(expression, open));
		assertCalculated("false", condition(expression, closed));
		assertEquals(List.of("{#loop_1.item.$.state}"), closed.questions());
		assertMissing(MissingReason.NO_PLACE, 36, condition(expression, withoutPriority));
	}

}
