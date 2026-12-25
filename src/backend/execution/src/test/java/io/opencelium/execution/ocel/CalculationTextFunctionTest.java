package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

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
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The functions that read or give a text:
 * <ul>
 * <li>{@code lower} and {@code upper} do not depend on the language of the computer, and {@code trim} removes each white
 * space of Unicode at the 2 ends.</li>
 * <li>{@code replace} and {@code split} search for the characters of a text, and not for a pattern. {@code split} keeps
 * an empty part, but an empty text gives an empty list.</li>
 * <li>{@code concat} and {@code join} read each value as {@code text(value)}: a text stays the same, and each other
 * value gives its JSON text.</li>
 * <li>{@code length} counts characters as JavaScript does.</li>
 * <li>{@code base64} and {@code fromBase64} use UTF-8 and the standard characters of RFC 4648. {@code fromBase64}
 * ignores the white space that {@code trim} removes.</li>
 * </ul>
 * A function that reads a text also reads a number, as {@code text(value)} gives it. A text that looks like a reference
 * or like a placeholder is only a text.
 */
class CalculationTextFunctionTest {

	private final FakeRunValues values = new FakeRunValues()
		.withValue("{#global.user}", JsonFixture.valueOf("{\"name\": \"Anna\", \"id\": 1e3}"))
		.withValue("{#global.id}", 1234567890123L)
		.withValue("{#global.thousand}", new BigDecimal("1E+3"))
		.withMissing("{#global.none}", MissingReason.NO_VARIABLE);

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			lower('Anna SMITH')              ; anna smith
			lower('\u00C4\u00D6 \u0416')     ; \u00E4\u00F6 \u0436
			lower('a-1_')                    ; a-1_
			lower('')                        ; ``
			upper('Anna smith')              ; ANNA SMITH
			upper('\u00E4\u00F6 \u0436')     ; \u00C4\u00D6 \u0416
			upper('A-1_')                    ; A-1_
			upper('')                        ; ``
			lower(upper('a'))                ; a
			lower({#global.none} orElse 'A') ; a
			""")
	void lowerAndUpperGiveEachLetterInTheirFormWhenTheyReadAText(String expression, String text) {
		assertText(text, value(expression, values));
	}

	/** The other form of these letters has 2 characters, for example SS for the German sharp s. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			upper('stra\u00DFe')             ; STRASSE
			upper('\uFB01x')                 ; FIX
			lower('\u0130')                  ; i\u0307
			""")
	void lowerAndUpperGiveTheFullFormWhenItHasMoreCharactersThanTheLetter(String expression, String text) {
		assertText(text, value(expression, values));
	}

	/** At the end of a word, the small sigma has another form. An accent, an apostrophe or a point ends no word. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			lower('\u039F\u03A3 \u03A3\u039F\u03A3') ; \u03BF\u03C2 \u03C3\u03BF\u03C2
			lower('\u03A3')                          ; \u03C3
			lower('\u039F\u03A3\u03A3')              ; \u03BF\u03C3\u03C2
			lower('\u039F\u03A3,\u039F')             ; \u03BF\u03C2,\u03BF
			lower('\u039F\u03A3.\u039F')             ; \u03BF\u03C3.\u03BF
			lower('\u039F\u0301\u03A3')              ; \u03BF\u0301\u03C2
			lower('\u039F\u03A3\u2019')              ; \u03BF\u03C2\u2019
			lower('1\u03A3')                         ; 1\u03C3
			""")
	void lowerGivesTheSigmaForItsPlaceInTheWordWhenItReadsACapitalSigma(String expression, String text) {
		assertText(text, value(expression, values));
	}

	/** The calculation changes a long text in parts of 1,000 characters, and the end of a part is no end of a word. */
	@ParameterizedTest(name = "{0} letters before the sigma")
	@ValueSource(ints = { 998, 999, 1000, 1999 })
	void lowerGivesTheSigmaInAWordWhenALongWordHasItAtTheEndOfAPart(int before) {
		FakeRunValues words = new FakeRunValues()
			.withValue("{#global.word}", "\u0391".repeat(before) + "\u03A3\u0391")
			.withValue("{#global.sigmas}", "\u03A3".repeat(before));

		assertAll(
				() -> assertText("\u03B1".repeat(before) + "\u03C3\u03B1", value("lower({#global.word})", words)),
				() -> assertText("\u03C3".repeat(before - 1) + "\u03C2", value("lower({#global.sigmas})", words)));
	}

	/** The calculation changes a long text in parts. The end of a part must not cut a letter with 2 characters. */
	@ParameterizedTest(name = "{0} characters before the letters")
	@ValueSource(ints = { 0, 1, 2 })
	void lowerAndUpperGiveEachLetterWhenALongTextHasLettersWithTwoCharacters(int before) {
		String start = "1".repeat(before);
		FakeRunValues text = new FakeRunValues()
			.withValue("{#global.capitals}", start + "\uD801\uDC00".repeat(5_000))
			.withValue("{#global.smallLetters}", start + "\uD801\uDC28".repeat(5_000));

		assertAll(() -> assertCalculated("true", value("lower({#global.capitals}) == {#global.smallLetters}", text)),
				() -> assertCalculated("true", value("upper({#global.smallLetters}) == {#global.capitals}", text)));
	}

	/** In Turkish, the small form of {@code I} has no dot, and the capital form of {@code i} has one. */
	@Test
	void lowerAndUpperGiveTheSameTextWhenTheLanguageOfTheComputerIsTurkish() {
		Locale before = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));

			assertAll(() -> assertText("title", value("lower('TITLE')", values)),
					() -> assertText("TITLE", value("upper('title')", values)));
		}
		finally {
			Locale.setDefault(before);
		}
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			trim('  a b  ')    ; a b
			trim('a  ')        ; a
			trim('  a')        ; a
			trim('a')          ; a
			trim('   ')        ; ``
			trim('')           ; ``
			""")
	void trimGivesTheTextWithoutWhiteSpaceAtItsEndsWhenItReadsAText(String expression, String text) {
		assertText(text, value(expression, values));
	}

	@ParameterizedTest(name = "{index}")
	@MethodSource("whiteSpaceOfUnicode")
	void trimRemovesTheCharacterOnlyAtTheEndsWhenItIsAWhiteSpaceOfUnicode(char space) {
		FakeRunValues text = new FakeRunValues().withValue("{#global.text}", space + "a" + space + "b" + space + space);

		assertText("a" + space + "b", value("trim({#global.text})", text));
	}

	@ParameterizedTest(name = "{index}")
	@MethodSource("noWhiteSpaceOfUnicode")
	void trimKeepsTheCharacterWhenItIsNoWhiteSpaceOfUnicode(char character) {
		String text = character + "a" + character;

		assertText(text, value("trim({#global.text})", new FakeRunValues().withValue("{#global.text}", text)));
	}

	/** All characters that have the property White_Space of Unicode. Java and JavaScript each have another list. */
	static Stream<Character> whiteSpaceOfUnicode() {
		return Stream.of('\t', '\n', '\u000B', '\f', '\r', ' ', '\u0085', '\u00A0', '\u1680', '\u2000', '\u2001',
				'\u2002', '\u2003', '\u2004', '\u2005', '\u2006', '\u2007', '\u2008', '\u2009', '\u200A', '\u2028',
				'\u2029', '\u202F', '\u205F', '\u3000');
	}

	/** Java or JavaScript removes some of these characters, but for Unicode they are no white space. */
	static Stream<Character> noWhiteSpaceOfUnicode() {
		return Stream.of('\u001F', '\u200B', '\u2060', '\uFEFF');
	}

	/** The old text is no pattern, the new text has no special character, and the search does not read the new text. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			replace('a-b-c', '-', '+')             ; a+b+c
			replace('a-b-c', '-', '')              ; abc
			replace('a-b', '_', '+')               ; a-b
			replace('a', 'a', '')                  ; ``
			replace('', 'a', 'b')                  ; ``
			replace('a', 'ab', 'c')                ; a
			replace('aA', 'a', 'b')                ; bA
			replace('one two one', 'one', 'three') ; three two three
			replace('a.b', '.', '-')               ; a-b
			replace('a', 'a', '$0')                ; $0
			replace('a/b', '/', '\\\\')            ; a\\b
			replace('abab', 'ab', 'aab')           ; aabaab
			replace('aaa', 'aa', 'b')              ; ba
			replace('\uD83D\uDE00a', '\uD83D\uDE00', 'b') ; ba
			""")
	void replaceGivesTheNewTextAtEachPlaceOfTheOldOneWhenItReadsAText(String expression, String text) {
		assertText(text, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			concat('Ticket ', 4711)                          ; Ticket 4711
			concat('a', 'b', 'c', 'd', 'e')                  ; abcde
			concat('', '')                                   ; ``
			concat(' a', 'b ', 'c')                          ; ` ab c`
			concat(1, 2)                                     ; 12
			concat(1.50, ' ', 1e3)                           ; 1.50 1000
			concat({#global.id}, {#global.thousand})         ; 12345678901231000
			concat('a', true, false)                         ; atruefalse
			concat([1.50, 'a', null], {#global.user})        ; [1.50,"a",null]{"name":"Anna","id":1000}
			concat('a', {#global.none} orElse 'b')           ; ab
			concat(concat('a', 'b'), 'c')                    ; abc
			""")
	void concatGivesTheTextOfEachValueOneAfterTheOtherWhenItReadsValues(String expression, String text) {
		assertText(text, value(expression, values));
	}

	/** The separator is no pattern. Each part stays as it is, also an empty one at the start or at the end. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			split('a,,b', ',')          ; ["a","","b"]
			split(',a,', ',')           ; ["","a",""]
			split(',', ',')             ; ["",""]
			split('a,b,,', ',')         ; ["a","b","",""]
			split('a', ',')             ; ["a"]
			split('', ',')              ; []
			split(' a ,b', ',')         ; [" a ","b"]
			split('a, b, c', ', ')      ; ["a","b","c"]
			split('a.b|c', '.')         ; ["a","b|c"]
			split('a|b', '|')           ; ["a","b"]
			split('aXbxc', 'x')         ; ["aXb","c"]
			split('1,2', ',')           ; ["1","2"]
			""")
	void splitGivesEachPartOfTheTextWhenItReadsASeparator(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			join(['a', 'b', 'c'], ', ')                  ; a, b, c
			join(['a'], ',')                             ; a
			join([], ',')                                ; ``
			join(['a', 'b'], '')                         ; ab
			join(['', ''], ',')                          ; ,
			join([1, 1.50, 1e3], ' ')                    ; 1 1.50 1000
			join([true, [1, null], {#global.user}], '|') ; true|[1,null]|{"name":"Anna","id":1000}
			join(split('a-b', '-'), '+')                 ; a+b
			join(split('', ','), ',')                    ; ``
			""")
	void joinGivesTheTextOfEachElementWithTheSeparatorBetweenThemWhenItReadsAList(String expression, String text) {
		assertText(text, value(expression, values));
	}

	/** 1 character of JavaScript is 1 unit of UTF-16. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			length('')                 ; 0
			length('abc')              ; 3
			length(' a ')              ; 3
			length('\u00E4')           ; 1
			length('\uD83D\uDE00')     ; 2
			length('e\u0301')          ; 2
			length(concat('a', 'b'))   ; 2
			""")
	void lengthGivesTheNumberOfCharactersWhenItReadsAText(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The characters {@code +} and {@code /} are the 2 that another form of Base64 does not have. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			base64('\u00E4')           ; w6Q=
			base64('')                 ; ``
			base64('a')                ; YQ==
			base64('ab')               ; YWI=
			base64('abc')              ; YWJj
			base64('>>>')              ; Pj4+
			base64('???')              ; Pz8/
			base64('\uD83D\uDE00')     ; 8J+YgA==
			""")
	void base64GivesTheStandardFormOfTheUtf8TextWhenItReadsAText(String expression, String text) {
		assertText(text, value(expression, values));
	}

	/** Some forms of Base64 have a new line after 76 characters. */
	@Test
	void base64GivesOneLineWhenTheTextIsLong() {
		FakeRunValues text = new FakeRunValues().withValue("{#global.text}", "a".repeat(300));

		assertText("YWFh".repeat(100), value("base64({#global.text})", text));
	}

	/**
	 * A JSON text of an API can have 1 half of a character with 2 units. UTF-8 has no form for the half, so the character
	 * U+FFFD is in its place, with the 3 bytes EF BF BD.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithAHalfPair")
	void base64WritesTheReplacementCharacterWhenATextHasAHalfPairOfUtf16(String description, String text,
			String base64) {
		FakeRunValues half = new FakeRunValues().withValue("{#global.text}", text);

		assertText(base64, value("base64({#global.text})", half));
	}

	static Stream<Arguments> textsWithAHalfPair() {
		return Stream.of(arguments("only the first half", "\uD83D", "77+9"),
				arguments("only the second half", "\uDE00", "77+9"),
				arguments("a half at the start", "\uD83Da", "77+9YQ=="),
				arguments("a half in the middle", "a\uD83Db", "Ye+/vWI="),
				arguments("a half at the end", "a\uD83D", "Ye+/vQ=="),
				arguments("a half before a pair", "\uD83D\uD83D\uDE00", "77+98J+YgA=="),
				arguments("a half after a pair", "\uD83D\uDE00\uDE00", "8J+YgO+/vQ=="),
				arguments("2 halves in the other order", "\uDE00\uD83D", "77+977+9"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			fromBase64('w6Q=')                     ; \u00E4
			fromBase64('w6Q')                      ; \u00E4
			fromBase64('')                         ; ``
			fromBase64('YQ==')                     ; a
			fromBase64('YQ')                       ; a
			fromBase64('YR')                       ; a
			fromBase64('YWI')                      ; ab
			fromBase64('YWJj')                     ; abc
			fromBase64('Pj4+')                     ; >>>
			fromBase64('Pz8/')                     ; ???
			fromBase64('8J+YgA==')                 ; \uD83D\uDE00
			fromBase64(' w 6Q = ')                 ; \u00E4
			fromBase64('  ')                       ; ``
			fromBase64(base64('Ticket 4711'))      ; Ticket 4711
			""")
	void fromBase64GivesTheUtf8TextWhenItReadsTheStandardForm(String expression, String text) {
		assertText(text, value(expression, values));
	}

	@Test
	void fromBase64GivesTheTextWhenItsFormHasSomeLines() {
		FakeRunValues lines = new FakeRunValues().withValue("{#global.text}", "YWJj\r\nZGVm\n\tZw==\r\n");

		assertText("abcdefg", value("fromBase64({#global.text})", lines));
	}

	/** The calculation changes a long text in parts, and a part can end in a character with 2 to 4 bytes. */
	@ParameterizedTest(name = "{0} characters before the others")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			0 ; w6TkuIDwn5iA     ; w6TkuIDwn5iA ; ``
			1 ; YcOk5LiA8J+Y     ; gMOk5LiA8J+Y ; gA==
			2 ; YWHDpOS4gPCf     ; mIDDpOS4gPCf ; mIA=
			3 ; YWFhw6TkuIDwn5iA ; w6TkuIDwn5iA ; ``
			""")
	void base64AndFromBase64GiveTheFullTextWhenALongTextHasCharactersWithMoreThanOneByte(int before, String start,
			String middle, String end) {
		String text = "a".repeat(before) + "\u00E4\u4E00\uD83D\uDE00".repeat(3_000);
		String form = start + middle.repeat(2_999) + end;
		FakeRunValues texts = new FakeRunValues().withValue("{#global.text}", text).withValue("{#global.form}", form);

		assertAll(() -> assertText(form, value("base64({#global.text})", texts)),
				() -> assertText(text, value("fromBase64({#global.form})", texts)));
	}

	@ParameterizedTest(name = "{index}")
	@MethodSource("whiteSpaceOfUnicode")
	void fromBase64IgnoresTheCharacterWhenItIsAWhiteSpaceOfUnicode(char space) {
		FakeRunValues text = new FakeRunValues().withValue("{#global.text}",
				space + "w6" + space + space + "Q" + space + "=" + space);

		assertText("\u00E4", value("fromBase64({#global.text})", text));
	}

	@ParameterizedTest(name = "{index}")
	@MethodSource("noWhiteSpaceOfUnicode")
	void fromBase64GivesIncorrectValueWhenACharacterIsNoWhiteSpaceOfUnicode(char character) {
		FakeRunValues text = new FakeRunValues().withValue("{#global.text}", "w6" + character + "Q=");

		assertFailed(CalculationError.INCORRECT_VALUE, 0, value("fromBase64({#global.text})", text));
	}

	/** A number has the digits and the form that {@code text(value)} gives it, for example 1000 for 1e3. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			lower(1e3)                         ; "1000"
			upper(1.50)                        ; "1.50"
			trim({#global.id})                 ; "1234567890123"
			replace(4711, 1, 0)                ; "4700"
			replace('a1', '1', 2.50)           ; "a2.50"
			split(4711, 7)                     ; ["4","11"]
			join([1, 2], 0)                    ; "102"
			length({#global.thousand})         ; 4
			length(-1.50)                      ; 5
			base64(5)                          ; "NQ=="
			fromBase64(4424)                   ; "\u3378"
			""")
	void eachFunctionForATextReadsANumberAsItsTextWhenTheValueIsANumber(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** The run has the item {@code token} and the variable {@code id}, but no text of a value is a question for them. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			concat('a ', {#global.withItem})             ; "a {token}"
			concat({#global.withItem}, 5)                ; "{token}5"
			concat('{tok', 'en}')                        ; "{token}"
			concat('{#global', '.id}')                   ; "{#global.id}"
			lower('{TOKEN}')                             ; "{token}"
			trim({#global.withReference})                ; "{#global.id}"
			replace('[token]', '[token]', '{token}')     ; "{token}"
			join(['{', 'token', '}'], '')                ; "{token}"
			split({#global.withItem}, 'k')               ; ["{to","en}"]
			fromBase64('e3Rva2VufQ==')                   ; "{token}"
			""")
	void eachFunctionKeepsTheTextWhenAValueLooksLikeAPlaceholderOrAReference(String expression, String json) {
		FakeRunValues texts = values.withValue("{token}", "the value of the item")
			.withValue("{#global.withItem}", "{token}")
			.withValue("{#global.withReference}", " {#global.id} ");

		assertCalculated(json, value(expression, texts));
		assertEquals(0, texts.questions().stream().filter("{token}"::equals).count(), "the questions for the item");
		assertEquals(0, texts.questions().stream().filter("{#global.id}"::equals).count(),
				"the questions for the variable");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			lower('OPEN') == 'open'                 ; true
			concat('4', '7') == 47                  ; true
			split('a,b', ',') contains 'b'          ; true
			split('1,2', ',') contains 2            ; true
			length('abc') > 2                       ; true
			trim('  ') empty                        ; true
			split('', ',') empty                    ; true
			upper({#global.none} orElse 'a') exists ; true
			replace('5,0', ',', '.') < 6            ; true
			""")
	void valueUsesTheResultOfAFunctionWhenAnOperatorReadsIt(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@Test
	void conditionAndItemsAcceptTheResultOfAFunctionOnlyWhenItHasTheirType() {
		assertAll(() -> assertFailed(CalculationError.WRONG_RESULT, 0, condition("lower('TRUE')", values)),
				() -> assertCalculated("[\"a\",\"b\"]", items("split('a,b', ',')", values)),
				() -> assertFailed(CalculationError.WRONG_RESULT, 0, items("concat('a', 'b')", values)));
	}

}
