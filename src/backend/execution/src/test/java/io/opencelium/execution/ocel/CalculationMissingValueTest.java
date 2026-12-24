package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMissing;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.items;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;

/**
 * A run can have no value for a reference or a placeholder. {@code orElse} then gives its right value, {@code exists}
 * gives {@code false} and {@code empty} gives {@code true}, and the value {@code null} gives the same results. These 3
 * operators accept a missing value only directly on their side, also in parentheses. In each other place, a missing value
 * is an error. A reference with {@code ?} gives {@code null} for a missing value.
 * <p>
 * The run of these tests has no value for {@link #EMAIL}, <code>{#global.none}</code> and <code>{token}</code>, and
 * <code>{#global.tags}</code> is {@code null}.
 */
class CalculationMissingValueTest {

	private static final String EMAIL = "{#getUser_1.rs.body.$.email}";

	private final FakeRunValues values = new FakeRunValues().withMissing(EMAIL, MissingReason.NO_PLACE)
		.withMissing("{#getUser_1.rs.body.$.email?}", MissingReason.NO_PLACE)
		.withMissing("{#global.none}", MissingReason.NO_VARIABLE)
		.withMissing("{token}", MissingReason.NO_ITEM)
		.withValue("{#global.tags}", null)
		.withValue("{#global.tags?}", null)
		.withValue("{#global.name}", "Anna")
		.withValue("{#global.name?}", "Anna")
		.withValue("{#global.text}", "")
		.withValue("{#global.list}", List.of())
		.withValue("{#global.object}", Map.of())
		.withValue("{#global.user}", JsonFixture.valueOf("{\"email\": null}"));

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#getUser_1.rs.body.$.email} orElse 'none'", "{#getUser_1.rs.body.$.email?} orElse 'none'",
			"{token} orElse 'none'", "null orElse 'none'", "{#global.tags} orElse 'none'",
			"({#global.none}) orElse 'none'", "((({#global.none}))) orElse 'none'",
			"{#global.none} orElse {#global.tags} orElse 'none'", "({#global.none} orElse {token}) orElse 'none'",
			"({#global.tags} orElse {#global.none}) orElse 'none'",
			"{#global.none} orElse ({#global.tags} orElse 'none')", "{#global.none} orElse 'none' orElse 'other'" })
	void valueGivesTheRightValueWhenTheValueBeforeOrElseIsMissingOrNull(String expression) {
		assertCalculated("\"none\"", value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.name} orElse 'none'                  ; "Anna"
			{#global.none} orElse {#global.name}          ; "Anna"
			false orElse true                             ; false
			0 orElse 5                                    ; 0
			'' orElse 'none'                              ; ""
			[] orElse ['none']                            ; []
			{#global.object} orElse 'none'                ; {}
			""")
	void valueGivesTheFirstValueWhenItIsNotMissingAndNotNull(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null orElse null", "{#global.none} orElse null", "{#global.none} orElse {#global.tags}",
			"{#global.none} orElse {#getUser_1.rs.body.$.email?}" })
	void valueGivesNullWhenTheLastValueOfOrElseIsNull(String expression) {
		assertCalculated("null", value(expression, values));
	}

	/** The result has the reason and the position of the last side, also when another side is missing too. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.none} orElse {#getUser_1.rs.body.$.email}   ; NO_PLACE    ; 22
			{#getUser_1.rs.body.$.email} orElse {#global.none}   ; NO_VARIABLE ; 36
			{#global.tags} orElse {#global.none}                 ; NO_VARIABLE ; 22
			null orElse {#global.none} orElse {token}            ; NO_ITEM     ; 34
			(null orElse {#global.none}) orElse {token}          ; NO_ITEM     ; 36
			(null orElse {#global.none}) && true                 ; NO_VARIABLE ; 13
			""")
	void valueGivesTheReasonAndThePositionOfTheLastSideWhenItIsMissingInOrElse(String expression, MissingReason reason,
			int position) {
		assertMissing(reason, position, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#getUser_1.rs.body.$.email}", "{#getUser_1.rs.body.$.email?}", "{token}", "{#global.tags}",
			"null", "({#global.none})", "(({#global.none}))", "({#global.none} orElse {token})",
			"({#global.none} orElse null)" })
	void valueGivesFalseForExistsAndTrueForEmptyWhenTheValueIsMissingOrNull(String side) {
		assertCalculated("false", value(side + " exists", values));
		assertCalculated("true", value(side + " !exists", values));
		assertCalculated("true", value(side + " empty", values));
		assertCalculated("false", value(side + " !empty", values));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "''", "[]", "{#global.text}", "{#global.list}", "{#global.object}" })
	void valueGivesTrueForExistsAndForEmptyWhenTheValueHasNoContent(String side) {
		assertCalculated("true", value(side + " exists", values));
		assertCalculated("false", value(side + " !exists", values));
		assertCalculated("true", value(side + " empty", values));
		assertCalculated("false", value(side + " !empty", values));
	}

	/** {@code 0} and {@code false} are no missing content, and a list or an object with only {@code null} has content. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "'a'", "0", "false", "true", "[null]", "[[]]", "{#global.name}", "{#global.user}",
			"({#global.none} orElse 'a')" })
	void valueGivesTrueForExistsAndFalseForEmptyWhenTheValueHasContent(String side) {
		assertCalculated("true", value(side + " exists", values));
		assertCalculated("false", value(side + " !exists", values));
		assertCalculated("false", value(side + " empty", values));
		assertCalculated("true", value(side + " !empty", values));
	}

	/** An operator or a list between the missing value and the operator that accepts it reads the missing value. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			[{#global.none}] orElse 'none'            ; 1
			[{#global.none}] exists                   ; 1
			[{#global.none}] empty                    ; 1
			(!{#global.none}) orElse 'none'           ; 2
			(!{#global.none}) exists                  ; 2
			({#global.none} && true) orElse 'none'    ; 1
			(false || {#global.none}) !empty          ; 10
			null orElse [1, {#global.none}]           ; 16
			""")
	void valueGivesTheErrorOfAMissingValueWhenItIsNotDirectlyOnTheSideOfTheOperator(String expression, int position) {
		assertMissing(MissingReason.NO_VARIABLE, position, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#getUser_1.rs.body.$.email?}         ; null
			[1, {#getUser_1.rs.body.$.email?}]    ; [1,null]
			{#global.tags?}                       ; null
			{#global.name?}                       ; "Anna"
			""")
	void valueGivesNullForAMissingValueWhenTheReferenceHasAQuestionMark(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The LOOP has 0 rounds, and {@code null} is no truth value for a condition and for an operator. */
	@Test
	void eachFieldAndOperatorReadsNullWhenAReferenceWithAQuestionMarkIsMissing() {
		assertAll(() -> assertCalculated("[]", items("{#getUser_1.rs.body.$.email?}", values)),
				() -> assertFailed(CalculationError.WRONG_RESULT, 0,
						condition("{#getUser_1.rs.body.$.email?}", values)),
				() -> assertFailed(CalculationError.WRONG_TYPE, 30,
						value("{#getUser_1.rs.body.$.email?} && true", values)));
	}

}
