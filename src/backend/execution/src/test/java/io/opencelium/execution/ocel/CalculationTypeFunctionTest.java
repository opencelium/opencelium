package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertText;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.items;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The functions that give a value another type, and the function that names the type:
 * <ul>
 * <li>{@code number} accepts a number, or a text with the JSON form of a number, and it keeps each digit.</li>
 * <li>{@code boolean} accepts {@code true}, {@code false}, 1 and 0, also in a text. A number counts by its value, so
 * 1.0 is accepted too. A text must be exactly {@code true}, {@code false}, {@code 1} or {@code 0}.</li>
 * <li>{@code text} leaves a text as it is. Each other value gives its JSON text without white space, and a number in it
 * has no exponent.</li>
 * <li>{@code type} gives the name of the type as a text. It also accepts {@code null}.</li>
 * </ul>
 */
class CalculationTypeFunctionTest {

	private final FakeRunValues values = new FakeRunValues()
		.withValue("{#global.user}", JsonFixture.valueOf("{\"name\": \"Anna\", \"id\": 1e3, \"email\": null}"))
		.withValue("{#global.tags}", null)
		.withMissing("{#getUser_1.rs.body.$.email?}", MissingReason.NO_PLACE)
		.withMissing("{#global.none}", MissingReason.NO_VARIABLE)
		.withValue("{#global.one}", 1)
		.withValue("{#global.zero}", 0L)
		.withValue("{#global.id}", 1234567890123L)
		.withValue("{#global.longId}", new BigInteger("12345678901234567890"))
		.withValue("{#global.thousand}", new BigDecimal("1E+3"))
		.withValue("{#global.lines}", "first\n\"second\"");

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number(5)                               ; 5
			number('5')                             ; 5
			number('0')                             ; 0
			number('-5')                            ; -5
			number(1.50)                            ; 1.50
			number('1.50')                          ; 1.50
			number('-0.5')                          ; -0.5
			number('12345678901234567890')          ; 12345678901234567890
			number('0.12345678901234567890123')     ; 0.12345678901234567890123
			number({#global.id})                    ; 1234567890123
			number({#global.longId})                ; 12345678901234567890
			number(number('5'))                     ; 5
			number({#global.none} orElse '5')       ; 5
			""")
	void numberGivesTheNumberWithEachDigitWhenTheValueIsANumberOrItsJsonForm(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The form of the result is free: 1e3 and 1000 are the same number. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number('1e3')                 ; 1000
			number('1E+3')                ; 1000
			number('15e-1')               ; 1.5
			number('-1.5E2')              ; -150
			number({#global.thousand})    ; 1000
			""")
	void numberGivesTheNumberWhenTheValueHasAnExponent(String expression, String number) {
		Object result = assertInstanceOf(Calculated.class, value(expression, values)).value();

		BigDecimal exact = new BigDecimal(assertInstanceOf(Number.class, result).toString());
		assertEquals(0, exact.compareTo(new BigDecimal(number)), () -> "the number is " + exact);
	}

	/** A number in an expression and a number of the run can have different Java types. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			boolean(true)              ; true
			boolean(false)             ; false
			boolean(1)                 ; true
			boolean(0)                 ; false
			boolean(1.0)               ; true
			boolean(0.00)              ; false
			boolean(1e0)               ; true
			boolean('true')            ; true
			boolean('false')           ; false
			boolean('1')               ; true
			boolean('0')               ; false
			boolean({#global.one})     ; true
			boolean({#global.zero})    ; false
			!boolean('0')              ; true
			""")
	void booleanGivesTheTruthValueWhenTheValueIsOneOfItsForms(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			type('a')                                ; text
			type('')                                 ; text
			type('5')                                ; text
			type(5)                                  ; number
			type(1.50)                               ; number
			type({#global.id})                       ; number
			type({#global.longId})                   ; number
			type(true)                               ; boolean
			type(false)                              ; boolean
			type([])                                 ; list
			type([1, 'a'])                           ; list
			type({#global.user})                     ; object
			type(null)                               ; null
			type({#global.tags})                     ; null
			type({#getUser_1.rs.body.$.email?})      ; null
			type(number('5'))                        ; number
			type(boolean('0'))                       ; boolean
			type(text(5))                            ; text
			type(type(null))                         ; text
			""")
	void typeGivesTheNameOfTheTypeAsATextWhenItReadsAValue(String expression, String type) {
		assertText(type, value(expression, values));
	}

	/** The text {@code 1e3} is not read as a number, so it stays the same too. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', ignoreLeadingAndTrailingWhitespace = false, textBlock = """
			text('a');a
			text('');``
			text(' a ');` a `
			text('1e3');1e3
			text('null');null
			text('[1, 2]');[1, 2]
			text(text('a'));a
			""")
	void textGivesTheSameTextWhenTheValueIsAText(String expression, String text) {
		assertText(text, value(expression, values));
	}

	@Test
	void textGivesTheSameTextWhenItHasCharactersThatAJsonTextMustEscape() {
		assertText("first\n\"second\"", value("text({#global.lines})", values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			text(5)                        ; 5
			text(-5)                       ; -5
			text(1.50)                     ; 1.50
			text(1e3)                      ; 1000
			text(1.5e-3)                   ; 0.0015
			text({#global.id})             ; 1234567890123
			text({#global.longId})         ; 12345678901234567890
			text({#global.thousand})       ; 1000
			text(true)                     ; true
			text(false)                    ; false
			text([])                       ; []
			text([1.50, 'a'])              ; [1.50,"a"]
			text([null, true, [1e3]])      ; [null,true,[1000]]
			text({#global.user})           ; {"name":"Anna","id":1000,"email":null}
			text({#global.none} orElse 5)  ; 5
			""")
	void textGivesTheJsonTextWithoutAnExponentWhenTheValueIsNoText(String expression, String text) {
		assertText(text, value(expression, values));
	}

	/** The result of a function has its new type for an operator too: 2 texts are equal only with the same characters. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			text(5) == '5'                                           ; true
			text(5.0) == '5'                                         ; false
			number('5.0') == '5'                                     ; true
			number('10') > number('9')                               ; true
			text(4711) startsWith '47' && boolean('1')               ; true
			type({#global.user}) == 'object'                         ; true
			type({#global.tags}) == null                             ; false
			{#global.none} orElse text(5) == '5.0'                   ; false
			""")
	void valueUsesTheResultOfAFunctionWhenAnOperatorReadsIt(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@Test
	void conditionAndItemsAcceptTheResultOfAFunctionOnlyWhenItHasTheirType() {
		assertAll(() -> assertCalculated("true", condition("boolean('1')", values)),
				() -> assertFailed(CalculationError.WRONG_RESULT, 0, condition("text(true)", values)),
				() -> assertCalculated("[5]", items("[number('5')]", values)),
				() -> assertFailed(CalculationError.WRONG_RESULT, 0, items("text([5])", values)));
	}

}
