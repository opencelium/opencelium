package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code ==} compares 2 values, and {@code !=} gives the opposite. The sides can change their places without another
 * result. Only an error of a text with too many digits can depend on the side, because the comparison stops at the first
 * difference.
 * <p>
 * Numbers are exact. A number and a text are equal when the text is a JSON form of the number, but 2 texts are equal only
 * with the same characters. Lists are equal with equal elements in the same order, and objects with the same fields and
 * equal values in each order. Other values of different types are not equal, and {@code null} is equal only to
 * {@code null}. No type is an error.
 */
class CalculationEqualityTest {

	private final FakeRunValues values = new FakeRunValues().withValue("{#getUser_1.rs.body.$.tags}", null)
		.withMissing("{#getUser_1.rs.body.$.email?}", MissingReason.NO_PLACE)
		.withValue("{#global.object}", JsonFixture.valueOf("{\"a\": null}"))
		.withValue("{#global.limit}", 50);

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			1                              ; 1.0
			0                              ; -0
			100                            ; 1e2
			12345678901234567890           ; 12345678901234567890.0
			5                              ; '5'
			5                              ; '5.0'
			5.0                            ; '5'
			-1.5                           ; '-1.50'
			0                              ; '-0.0'
			100                            ; '1E+2'
			0.5                            ; '5e-1'
			12345678901234567890           ; '12345678901234567890'
			'abc'                          ; 'abc'
			''                             ; ''
			'5.0'                          ; '5.0'
			true                           ; true
			false                          ; false
			[]                             ; []
			[1, 'a', null, true]           ; [1.0, 'a', null, true]
			[5]                            ; ['5']
			[5, 'a']                       ; ['5.0', 'a']
			[[5], []]                      ; [['5'], []]
			""")
	void valueGivesTrueForEqualWhenTheValuesAreEqual(String left, String right) {
		assertEqualValues(left, right, values);
	}

	/**
	 * A text is a form of a number only when the full text is a JSON number. The exception is {@code '1e99999999999'}: it
	 * is a JSON number, but its exponent is too large, so the calculation reads no number in it. The digit in the text of
	 * the row after it is Arabic.
	 */
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			1                              ; 2
			5                              ; -5
			5                              ; 5.01
			12345678901234567890           ; 12345678901234567891
			12345678901234567890           ; '12345678901234567891'
			0.12345678901234567890         ; 0.12345678901234567891
			'5'                            ; '5.0'
			'100'                          ; '1e2'
			'abc'                          ; 'ABC'
			'abc'                          ; 'abc '
			5                              ; '6'
			5                              ; ''
			5                              ; 'abc'
			5                              ; ' 5'
			5                              ; '5 '
			5                              ; '05'
			5                              ; '+5'
			5                              ; '5.'
			0.5                            ; '.5'
			5                              ; '5d'
			5                              ; '0x5'
			1000                           ; '1,000'
			5                              ; '1e99999999999'
			5                              ; '\u0665'
			1                              ; true
			0                              ; false
			'true'                         ; true
			''                             ; false
			''                             ; []
			5                              ; [5]
			'a'                            ; ['a']
			'[1]'                          ; [1]
			[1, 2]                         ; [2, 1]
			[1]                            ; [1, 1]
			['5']                          ; ['5.0']
			[1]                            ; [true]
			[[1]]                          ; [1]
			""")
	void valueGivesFalseForEqualWhenTheValuesAreDifferent(String left, String right) {
		assertDifferentValues(left, right, values);
	}

	/** The 2 sides come from the run, which gives numbers of different Java types. */
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			5                              ; 5.0
			1234567890123                  ; 1234567890123.0
			12345678901234567890           ; 12345678901234567890.0
			1234567890123                  ; "1234567890123"
			{}                             ; {}
			{"a": 1, "b": 2}               ; {"b": 2, "a": 1}
			{"a": 5}                       ; {"a": "5.0"}
			{"a": null}                    ; {"a": null}
			{"a": [1, {"b": true}]}        ; {"a": [1.0, {"b": true}]}
			[{"id": 1}, {"id": 2}]         ; [{"id": "1"}, {"id": "2"}]
			""")
	void valueGivesTrueForEqualWhenTheRunGivesEqualValues(String left, String right) {
		assertEqualValues("{#global.left}", "{#global.right}", withSides(left, right));
	}

	/** The name of a field is a text, so 2 names are equal only with the same characters. */
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			12345678901234567890           ; 12345678901234567891.0
			5                              ; "5\\n"
			{"a": null}                    ; {}
			{"a": null}                    ; {"b": null}
			{"a": 1}                       ; {"b": 1}
			{"a": 1}                       ; {"A": 1}
			{"a": 1}                       ; {"a": 1, "b": 2}
			{"a": 1, "b": 2}               ; {"a": 2, "b": 1}
			{"a": "5"}                     ; {"a": "5.0"}
			{"5": 1}                       ; {"5.0": 1}
			{"a": [1, 2]}                  ; {"a": [2, 1]}
			[{"id": 1}, {"id": 2}]         ; [{"id": 2}, {"id": 1}]
			{}                             ; []
			{"a": 1}                       ; ["a", 1]
			{"a": 1}                       ; "{\\"a\\": 1}"
			""")
	void valueGivesFalseForEqualWhenTheRunGivesDifferentValues(String left, String right) {
		assertDifferentValues("{#global.left}", "{#global.right}", withSides(left, right));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "{#getUser_1.rs.body.$.tags}", "{#getUser_1.rs.body.$.email?}",
			"(null orElse null)" })
	void valueGivesTrueForEqualWhenTheTwoSidesAreNull(String side) {
		assertEqualValues(side, "null", values);
		assertEqualValues("[" + side + "]", "[null]", values);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "0", "5", "''", "'null'", "true", "false", "[]", "[null]", "{#global.object}" })
	void valueGivesFalseForEqualWhenOnlyOneSideIsNull(String side) {
		assertDifferentValues(side, "null", values);
		assertDifferentValues(side, "{#getUser_1.rs.body.$.tags}", values);
	}

	/** {@code orElse} gets its values before {@code ==}, and {@code &&} and {@code ||} get them after it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			1 == 2 orElse 3                      ; false
			3 == null orElse 3                   ; true
			!(5 == '5')                          ; false
			(5 == '5') == true                   ; true
			5 == '5' && 1 != 2                   ; true
			1 == 2 || 'a' != 'a'                 ; false
			false && 1 == 1                      ; false
			[1 == 1, 1 != 1]                     ; [true,false]
			""")
	void valueUsesTheResultOfEqualWhenAnotherPartIsAroundTheComparison(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@Test
	void conditionGivesTheTruthValueWhenItComparesTwoValues() {
		assertAll(() -> assertCalculated("true", condition("{#global.limit} == '50'", values)),
				() -> assertCalculated("false", condition("{#global.limit} != '50'", values)));
	}

	/** {@code null} on the left side gives no result alone, so the calculation needs the right side too. */
	@Test
	void valueAsksForTheTwoSidesFromLeftToRightWhenItComparesThem() {
		value("{#getUser_1.rs.body.$.tags} == {#global.limit}", values);

		assertEquals(List.of("{#getUser_1.rs.body.$.tags}", "{#global.limit}"), values.questions());
	}

	/**
	 * A value that a run keeps has 1,100 levels or less, and the engine calculates on the virtual thread of the node. The
	 * comparison of such values fits on its stack.
	 */
	@Test
	void valueComparesTheDeepestValuesWhenTheCalculationIsOnAVirtualThread() throws Exception {
		FakeRunValues deepest = new FakeRunValues().withValue("{#global.number}", inLevels(1100, 5))
			.withValue("{#global.text}", inLevels(1100, "5"))
			.withValue("{#global.other}", inLevels(1100, 6));

		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			assertCalculated("true",
					nodes.submit(() -> value("{#global.number} == {#global.text}", deepest)).get());
			assertCalculated("false",
					nodes.submit(() -> value("{#global.number} == {#global.other}", deepest)).get());
		}
	}

	private static void assertEqualValues(String left, String right, RunValues values) {
		assertAll(() -> assertCalculated("true", value(left + " == " + right, values)),
				() -> assertCalculated("true", value(right + " == " + left, values)),
				() -> assertCalculated("false", value(left + " != " + right, values)),
				() -> assertCalculated("false", value(right + " != " + left, values)));
	}

	private static void assertDifferentValues(String left, String right, RunValues values) {
		assertAll(() -> assertCalculated("false", value(left + " == " + right, values)),
				() -> assertCalculated("false", value(right + " == " + left, values)),
				() -> assertCalculated("true", value(left + " != " + right, values)),
				() -> assertCalculated("true", value(right + " != " + left, values)));
	}

	/** @return a run with the values of the 2 JSON texts */
	private static FakeRunValues withSides(String left, String right) {
		return new FakeRunValues().withValue("{#global.left}", JsonFixture.valueOf(left))
			.withValue("{#global.right}", JsonFixture.valueOf(right));
	}

	/** @return the value in this number of lists and objects in each other */
	private static Object inLevels(int levels, Object innermost) {
		Object value = innermost;
		for (int level = 0; level < levels; level++) {
			value = level % 2 == 0 ? List.of(value) : Map.of("a", value);
		}
		return value;
	}

}
