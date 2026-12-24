package io.opencelium.execution.ocel;

import java.math.BigInteger;
import java.util.List;
import java.util.stream.Stream;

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
 * The operators that search in a value, each also with {@code !} for the opposite:
 * <ul>
 * <li>{@code contains} finds an element of a list, a part of a text or a field name of an object, and {@code in} finds
 * its left value in a list. The rule of {@code ==} finds an element: a number is equal to its JSON form in a text, numbers
 * are exact, and {@code null} is equal only to {@code null}.</li>
 * <li>{@code startsWith} and {@code endsWith} look only at 1 end of a text.</li>
 * <li>{@code like} compares the full text, and {@code *} is each text or none. Only here, capital and small letters are
 * equal. It compares 1 character with 1 character. In a list, 1 text or number that agrees is sufficient.</li>
 * </ul>
 * An operator that reads a text also reads a number, with each of its digits and without an exponent.
 * <p>
 * A search in a list finds the element {@code null}. In each other case, {@code null} on the left side gives
 * {@code false}, also when the operator does not accept the type of the right side. {@code null} on the right side gives
 * {@code false} when the operator accepts the type of the left side.
 */
class CalculationSearchTest {

	private final FakeRunValues values = new FakeRunValues().withValue("{#getUser_1.rs.body.$.tags}", null)
		.withMissing("{#getUser_1.rs.body.$.email?}", MissingReason.NO_PLACE)
		.withMissing("{#global.none}", MissingReason.NO_VARIABLE)
		.withValue("{#global.user}", JsonFixture.valueOf("{\"name\": \"Anna\", \"email\": null, \"5\": true}"))
		.withValue("{#global.sameUser}", JsonFixture.valueOf("{\"5\": true, \"email\": null, \"name\": \"Anna\"}"))
		.withValue("{#global.noFields}", JsonFixture.valueOf("{}"))
		.withValue("{#global.mixed}", JsonFixture.valueOf("[null, true, [\"a\"], {\"a\": \"a\"}]"))
		.withValue("{#global.id}", 1234567890123L)
		.withValue("{#global.longId}", new BigInteger("12345678901234567890"))
		.withValue("{#global.price}", JsonFixture.valueOf("1.50"))
		.withValue("{#global.thousand}", JsonFixture.valueOf("1E+3"))
		.withValue("{#global.lines}", "first\nsecond");

	/** Some parts start again inside an attempt that fails, for example {@code 'ab'} in {@code 'aab'}. */
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'a'
			'abc'                          ; 'b'
			'abc'                          ; 'bc'
			'abc'                          ; 'abc'
			'open tickets'                 ; ' '
			'aab'                          ; 'ab'
			'aabaaabaaac'                  ; 'aabaaac'
			'ababac'                       ; 'abac'
			'abc'                          ; ''
			''                             ; ''
			'\uD83D\uDE00!'                ; '\uD83D\uDE00'
			4711                           ; '71'
			4711                           ; 71
			'4711'                         ; 71
			1e3                            ; '1000'
			1.50                           ; '.50'
			-5                             ; '-5'
			{#global.id}                   ; '7890'
			{#global.longId}               ; 34567890123456789
			{#global.price}                ; '1.50'
			{#global.thousand}             ; '00'
			{#global.lines}                ; 'second'
			""")
	void valueGivesTrueForContainsWhenTheTextHasThePart(String text, String part) {
		assertAgrees(text, "contains", part);
	}

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'ac'
			'abc'                          ; 'abcd'
			'abc'                          ; 'B'
			'aaaa'                         ; 'aab'
			'aabaaabaab'                   ; 'aabaaac'
			''                             ; 'a'
			'null'                         ; 'none'
			4711                           ; '12'
			5                              ; '5.0'
			1e3                            ; '1e3'
			{#global.thousand}             ; 'E'
			{#global.price}                ; '1.5 '
			""")
	void valueGivesFalseForContainsWhenTheTextDoesNotHaveThePart(String text, String part) {
		assertDiffers(text, "contains", part);
	}

	/** {@code in} has the same 2 values in the other order. */
	@ParameterizedTest(name = "{1} in {0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			['5', 6]                       ; 5
			[5]                            ; '5'
			[5]                            ; '5.0'
			['5.0']                        ; 5
			[1, 2.0]                       ; 2
			['open', 'new']                ; 'open'
			['open', 'new']                ; 'new'
			['']                           ; ''
			[false, true]                  ; true
			[null]                         ; null
			['a', null, 5]                 ; null
			[null]                         ; {#getUser_1.rs.body.$.tags}
			[{#getUser_1.rs.body.$.tags}]  ; {#getUser_1.rs.body.$.email?}
			[[5], 'a']                     ; ['5']
			['a', []]                      ; []
			[1, {#global.user}]            ; {#global.sameUser}
			[12345678901234567890]         ; {#global.longId}
			['12345678901234567890']       ; {#global.longId}
			""")
	void valueFindsTheElementWhenTheListHasAnEqualOne(String list, String element) {
		assertAll(() -> assertAgrees(list, "contains", element), () -> assertAgrees(element, "in", list));
	}

	/** 2 texts are equal only with the same characters, and a part of an element is no element. */
	@ParameterizedTest(name = "{1} in {0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			[]                             ; 'a'
			[]                             ; null
			[]                             ; []
			['5.0']                        ; '5'
			['5', '6']                     ; 7
			['1e99999999999']              ; 5
			['abc']                        ; 'a'
			['ABC']                        ; 'abc'
			['a*']                         ; 'ab'
			['null', 0, false, '', []]     ; null
			[1, 'true']                    ; true
			[0, null, '']                  ; false
			[[1]]                          ; 1
			[1, 2]                         ; [1, 2]
			[{#global.user}]               ; 'name'
			[{#global.user}]               ; {#global.noFields}
			[12345678901234567891]         ; 12345678901234567890
			['12345678901234567891']       ; 12345678901234567890
			""")
	void valueFindsNoElementWhenTheListHasNoEqualOne(String list, String element) {
		assertAll(() -> assertDiffers(list, "contains", element), () -> assertDiffers(element, "in", list));
	}

	/** The name of a field is a text, and the value of the field has no effect. */
	@Test
	void valueGivesTheResultForContainsWhenItSearchesAFieldNameOfAnObject() {
		assertAll(() -> assertAgrees("{#global.user}", "contains", "'name'"),
				() -> assertAgrees("{#global.user}", "contains", "'email'"),
				() -> assertAgrees("{#global.user}", "contains", "'5'"),
				() -> assertAgrees("{#global.user}", "contains", "5"),
				() -> assertDiffers("{#global.user}", "contains", "5.0"),
				() -> assertDiffers("{#global.user}", "contains", "'Name'"),
				() -> assertDiffers("{#global.user}", "contains", "'nam'"),
				() -> assertDiffers("{#global.user}", "contains", "'Anna'"),
				() -> assertDiffers("{#global.user}", "contains", "''"),
				() -> assertDiffers("{#global.user}", "contains", "null"),
				() -> assertDiffers("{#global.noFields}", "contains", "'name'"));
	}

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'a'
			'abc'                          ; 'abc'
			'abc'                          ; ''
			''                             ; ''
			4711                           ; '47'
			4711                           ; 47
			'4711'                         ; 47
			1e3                            ; '100'
			-5                             ; '-'
			{#global.id}                   ; 1234
			{#global.price}                ; '1.'
			{#global.lines}                ; 'first'
			""")
	void valueGivesTrueForStartsWithWhenTheTextStartsWithThePart(String text, String part) {
		assertAgrees(text, "startsWith", part);
	}

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'b'
			'abc'                          ; 'A'
			'ab'                           ; 'abc'
			''                             ; 'a'
			4711                           ; '11'
			1e3                            ; '1e'
			{#global.lines}                ; 'second'
			""")
	void valueGivesFalseForStartsWithWhenTheTextHasAnotherStart(String text, String part) {
		assertDiffers(text, "startsWith", part);
	}

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'c'
			'abc'                          ; 'abc'
			'abc'                          ; ''
			''                             ; ''
			4711                           ; '11'
			4711                           ; 11
			'4711'                         ; 11
			1e3                            ; '000'
			{#global.longId}               ; '890'
			{#global.price}                ; '50'
			{#global.lines}                ; 'second'
			""")
	void valueGivesTrueForEndsWithWhenTheTextEndsWithThePart(String text, String part) {
		assertAgrees(text, "endsWith", part);
	}

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'b'
			'abc'                          ; 'C'
			'bc'                           ; 'abc'
			''                             ; 'a'
			4711                           ; '47'
			{#global.price}                ; '5'
			{#global.lines}                ; 'first'
			""")
	void valueGivesFalseForEndsWithWhenTheTextHasAnotherEnd(String text, String part) {
		assertDiffers(text, "endsWith", part);
	}

	/**
	 * Only {@code *} has a meaning, and only on the right side. The signs of a regular expression are characters. The Greek
	 * word ends with a letter that has 2 small forms, 1 of them only for the end of a word. The Deseret letter after it has
	 * 2 UTF-16 units, and only its second unit is different in the small form.
	 */
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'abc'
			'abc'                          ; 'ABC'
			'ABC'                          ; 'abc'
			'\u00C4rger'                   ; '\u00E4RGER'
			'stra\u00DFe'                  ; 'STRA\u00DFE'
			'\u039F\u0394\u039F\u03A3'     ; '\u03BF\u03B4\u03BF\u03C2'
			'\u039F\u0394\u039F\u03A3'     ; '\u03BF\u03B4\u03BF\u03C3'
			'\uD801\uDC00'                 ; '\uD801\uDC28'
			'abc'                          ; '*'
			''                             ; '*'
			''                             ; ''
			'abc'                          ; 'a*'
			'abc'                          ; '*C'
			'abc'                          ; '*b*'
			'abc'                          ; 'a*c'
			'abc'                          ; 'abc*'
			'abc'                          ; '*abc'
			'abc'                          ; 'a**c'
			'abc'                          ; '*a*b*c*'
			'aab'                          ; '*ab'
			'abcbc'                        ; 'a*bc'
			'mississippi'                  ; '*ISS*ip*'
			'aabaaabaaac'                  ; '*aabaaac'
			'a.c'                          ; 'a.c'
			'a*c'                          ; 'A*C'
			'(a|b)[c]?'                    ; '(A|B)[C]?'
			'C:\\\\temp'                   ; 'c:\\\\*'
			{#global.lines}                ; 'FIRST*second'
			4711                           ; '47*'
			4711                           ; 4711
			'4711'                         ; 4711
			1e3                            ; '1000'
			{#global.price}                ; '*.50'
			""")
	void valueGivesTrueForLikeWhenTheFullTextAgrees(String text, String pattern) {
		assertAgrees(text, "like", pattern);
	}

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'b'
			'abc'                          ; 'ab'
			'abc'                          ; 'bc'
			'abc'                          ; ''
			''                             ; 'a'
			''                             ; '*a*'
			'abc'                          ; 'b*'
			'abc'                          ; '*b'
			'abc'                          ; '*c*b*'
			'aba'                          ; 'ab*ba'
			'a'                            ; 'a*a'
			'abc'                          ; 'a.c'
			'abc'                          ; 'a?c'
			'abc'                          ; '.*'
			'a%'                           ; 'ab'
			'abc'                          ; 'a%'
			'*'                            ; 'a'
			'stra\u00DFe'                  ; 'STRASSE'
			'STRASSE'                      ; 'stra\u00DFe'
			'\u00C4rger'                   ; 'arger'
			5                              ; '5.0'
			1e3                            ; '1e*'
			""")
	void valueGivesFalseForLikeWhenTheFullTextDoesNotAgree(String text, String pattern) {
		assertDiffers(text, "like", pattern);
	}

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			['a', 'Boss']                  ; 'b*'
			['a', 'b']                     ; 'A'
			[5, 4711]                      ; '47*'
			[1e3]                          ; 1000
			[null, true, ['b'], 'a']       ; 'a'
			""")
	void valueGivesTrueForLikeWhenOneTextOrNumberOfAListAgrees(String list, String pattern) {
		assertAgrees(list, "like", pattern);
	}

	/** Each other element, for example {@code null} or a list, is no match and no error. */
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			['a', 'Boss']                  ; 'oss'
			[]                             ; '*'
			[null]                         ; '*'
			[[], ['a']]                    ; 'a'
			[true]                         ; 'true'
			{#global.mixed}                ; '*'
			""")
	void valueGivesFalseForLikeWhenNoTextAndNoNumberOfAListAgrees(String list, String pattern) {
		assertDiffers(list, "like", pattern);
	}

	/** {@code null} is not the empty text and not the text {@code 'null'}. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "contains", "startsWith", "endsWith", "like" })
	void valueGivesFalseWhenASideOfASearchInATextIsNull(String operator) {
		assertAll(Stream.of("null", "{#getUser_1.rs.body.$.tags}", "{#getUser_1.rs.body.$.email?}")
			.map(side -> () -> assertAll(() -> assertDiffers(side, operator, "'a'"),
					() -> assertDiffers(side, operator, "''"), () -> assertDiffers(side, operator, "'*'"),
					() -> assertDiffers(side, operator, "'null'"), () -> assertDiffers(side, operator, "5"),
					() -> assertDiffers("'a'", operator, side), () -> assertDiffers("''", operator, side),
					() -> assertDiffers("'null'", operator, side), () -> assertDiffers("5", operator, side),
					() -> assertDiffers(side, operator, side))));
	}

	/** With another left value, the same right sides give the error of the type. */
	@ParameterizedTest(name = "null {0} {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			contains                       ; true
			startsWith                     ; ['a']
			endsWith                       ; true
			like                           ; {#global.user}
			in                             ; 'abc'
			""")
	void valueGivesFalseWhenTheLeftSideIsNullAndTheOperatorDoesNotAcceptTheRightSide(String operator, String right) {
		assertAll(() -> assertDiffers("null", operator, right),
				() -> assertDiffers("{#getUser_1.rs.body.$.tags}", operator, right));
	}

	@ParameterizedTest(name = "{0} in {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			null                           ; null
			null                           ; ['a', 'null', '']
			'a'                            ; null
			5                              ; {#getUser_1.rs.body.$.tags}
			['a']                          ; {#getUser_1.rs.body.$.email?}
			{#getUser_1.rs.body.$.tags}    ; ['a']
			{#getUser_1.rs.body.$.tags}    ; {#getUser_1.rs.body.$.tags}
			""")
	void valueGivesFalseForInWhenASideIsNullAndNoElementIsNull(String element, String list) {
		assertDiffers(element, "in", list);
	}

	@Test
	void valueGivesFalseForLikeWhenAListIsComparedWithNull() {
		assertAll(() -> assertDiffers("['a']", "like", "null"), () -> assertDiffers("[null]", "like", "null"));
	}

	/** {@code orElse} gets its values before a search, and {@code &&} and {@code ||} get them after it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.none} orElse ['vip'] contains 'vip'               ; true
			'b' in {#getUser_1.rs.body.$.tags} orElse ['a', 'b']       ; true
			!('a' in ['a'])                                            ; false
			!('a' !in ['a'])                                           ; true
			('a' like 'A') == true                                     ; true
			'abc' contains 'b' && 'abc' endsWith 'c'                   ; true
			'abc' startsWith 'b' || 5 in ['5']                         ; true
			false && {#global.none} contains 'a'                       ; false
			['a' in ['a'], 'a' in [], 'a' !contains 'a']               ; [true,false,false]
			""")
	void valueUsesTheResultOfASearchWhenAnotherPartIsAroundIt(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@Test
	void conditionGivesTheTruthValueWhenItSearchesInAFieldWithNull() {
		assertAll(() -> assertCalculated("false", condition("{#getUser_1.rs.body.$.tags} contains 'vip'", values)),
				() -> assertCalculated("true", condition("{#getUser_1.rs.body.$.tags} !contains 'vip'", values)));
	}

	/** Only {@code &&}, {@code ||} and {@code orElse} have a right side that a calculation does not always read. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "contains", "startsWith", "endsWith", "like" })
	void valueAsksForTheTwoSidesFromLeftToRightWhenTheLeftSideIsNull(String operator) {
		value("{#getUser_1.rs.body.$.tags} " + operator + " {#global.id}", values);

		assertEquals(List.of("{#getUser_1.rs.body.$.tags}", "{#global.id}"), values.questions());
	}

	private void assertAgrees(String left, String operator, String right) {
		assertAll(() -> assertCalculated("true", value(left + " " + operator + " " + right, values)),
				() -> assertCalculated("false", value(left + " !" + operator + " " + right, values)));
	}

	private void assertDiffers(String left, String operator, String right) {
		assertAll(() -> assertCalculated("false", value(left + " " + operator + " " + right, values)),
				() -> assertCalculated("true", value(left + " !" + operator + " " + right, values)));
	}

}
