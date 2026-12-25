package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.KeptBody;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.AboveLimit;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.PathValue.NotReadable;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMessageHas;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertText;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.items;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.listsInEachOther;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.textOfListsInEachOther;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The functions between a value and its JSON text:
 * <ul>
 * <li>{@code toJson} writes each value, also {@code null}, without white space, with the fields in their order and only
 * with the necessary escapes. A number keeps each digit and has no exponent.</li>
 * <li>{@code parseJson} reads a text by the rules of a response body: 1,000 levels or less, 1,000 digits or less for
 * each number, and the last field with a name counts. It also reads a number, as each function that reads a text.</li>
 * </ul>
 * The error of {@code parseJson} tells if the text is no JSON, or if it is above a limit.
 */
class CalculationJsonFunctionTest {

	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	private final FakeRunValues values = new FakeRunValues().withValue("{#global.tags}", null)
		.withMissing("{#getUser_1.rs.body.$.email?}", MissingReason.NO_PLACE)
		.withMissing("{#global.none}", MissingReason.NO_VARIABLE)
		.withValue("{#global.id}", 1234567890123L)
		.withValue("{#global.user}", JsonFixture
			.valueOf("{\"name\": \"Anna\", \"id\": 1e3, \"groups\": [{\"b\": 1.50, \"a\": null}], \"empty\": {}}"));

	@AfterAll
	static void stopThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			toJson('a')                              ; "a"
			toJson('')                               ; ""
			toJson('1e3')                            ; "1e3"
			toJson(true)                             ; true
			toJson(false)                            ; false
			toJson(null)                             ; null
			toJson({#global.tags})                   ; null
			toJson({#getUser_1.rs.body.$.email?})    ; null
			toJson([])                               ; []
			toJson([1, 'a', null, true, [1.50]])     ; [1,"a",null,true,[1.50]]
			toJson({#global.user})                   ; {"name":"Anna","id":1000,"groups":[{"b":1.50,"a":null}],"empty":{}}
			toJson({#global.none} orElse 'none')     ; "none"
			""")
	void toJsonGivesTheTextWithoutWhiteSpaceAndWithTheFieldsInTheirOrderWhenItReadsAValue(String expression,
			String text) {
		assertText(text, value(expression, values));
	}

	/** A JSON text cannot have more than 1 zero at the start, so 0 has 1 digit also with an exponent. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			toJson(5)                          ; 5
			toJson(-5)                         ; -5
			toJson(1.50)                       ; 1.50
			toJson(0.00)                       ; 0.00
			toJson(1e3)                        ; 1000
			toJson(1.5e3)                      ; 1500
			toJson(-1E+3)                      ; -1000
			toJson(1.50e1)                     ; 15.0
			toJson(1e-3)                       ; 0.001
			toJson(15e-1)                      ; 1.5
			toJson(0e3)                        ; 0
			toJson([1e3, [1e-3]])              ; [1000,[0.001]]
			toJson(9007199254740993)           ; 9007199254740993
			toJson({#global.id})               ; 1234567890123
			""")
	void toJsonKeepsEachDigitAndWritesNoExponentWhenTheValueHasANumber(String expression, String text) {
		assertText(text, value(expression, values));
	}

	/** Java gives the text form of some of these numbers an exponent. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("numbersOfTheRun")
	void toJsonWritesNoExponentWhenTheRunGivesANumberOfEachJavaType(String type, Number number, String text) {
		FakeRunValues numbers = new FakeRunValues().withValue("{#global.number}", number)
			.withValue("{#global.object}", Map.of("a", number));

		assertAll(() -> assertText(text, value("toJson({#global.number})", numbers)),
				() -> assertText("{\"a\":" + text + "}", value("toJson({#global.object})", numbers)));
	}

	static Stream<Arguments> numbersOfTheRun() {
		return Stream.of(arguments("Integer", 5, "5"), arguments("Long", 1234567890123L, "1234567890123"),
				arguments("BigInteger", new BigInteger("12345678901234567890"), "12345678901234567890"),
				arguments("BigDecimal", new BigDecimal("1.5E+3"), "1500"),
				arguments("small BigDecimal", new BigDecimal("1E-10"), "0.0000000001"));
	}

	/** A JSON text must escape only the quote, the backslash and the characters below the space. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithSpecialCharacters")
	void toJsonEscapesOnlyTheNecessaryCharactersWhenATextHasSpecialOnes(String description, String text,
			String inQuotes) {
		FakeRunValues texts = new FakeRunValues().withValue("{#global.text}", text)
			.withValue("{#global.object}", Map.of(text, List.of(text)));

		assertAll(() -> assertText(inQuotes, value("toJson({#global.text})", texts)),
				() -> assertText("{" + inQuotes + ":[" + inQuotes + "]}", value("toJson({#global.object})", texts)));
	}

	static Stream<Arguments> textsWithSpecialCharacters() {
		return Stream.of(arguments("a quote", "a\"b", "\"a\\\"b\""), arguments("a backslash", "a\\b", "\"a\\\\b\""),
				arguments("a new line", "a\nb", "\"a\\nb\""), arguments("a tab", "a\tb", "\"a\\tb\""),
				arguments("a control character", "a\u0001b", "\"a\\u0001b\""), arguments("a slash", "a/b", "\"a/b\""),
				arguments("a character of HTML", "<a&'>", "\"<a&'>\""),
				arguments("a character with 2 bytes", "\u00FC\u0416", "\"\u00FC\u0416\""),
				arguments("a character with 2 units", "\uD83D\uDE00", "\"\uD83D\uDE00\""),
				arguments("a line separator", "a\u2028b", "\"a\u2028b\""),
				arguments("the last character of ASCII", "a\u007Fb", "\"a\u007Fb\""));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			parseJson('5')                                   ; 5
			parseJson('1.50')                                ; 1.50
			parseJson('"5"')                                 ; "5"
			parseJson('""')                                  ; ""
			parseJson('true')                                ; true
			parseJson('false')                               ; false
			parseJson('null')                                ; null
			parseJson('[]')                                  ; []
			parseJson('{}')                                  ; {}
			parseJson('[1, "a", null, [true]]')              ; [1,"a",null,[true]]
			parseJson('{"b": 1, "a": {"d": [], "c": null}}') ; {"b":1,"a":{"d":[],"c":null}}
			parseJson(' [ 1 ] ')                             ; [1]
			parseJson('12345678901234567890')                ; 12345678901234567890
			parseJson('0.12345678901234567890123')           ; 0.12345678901234567890123
			parseJson({#global.none} orElse '[1]')           ; [1]
			""")
	void parseJsonGivesTheValueWithItsTypeAndEachDigitWhenTheTextIsJson(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	/** A text in a JSON text is only a text, also when it has the form of JSON. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			"[1]"             | [1]
			"a\\"b"           | a"b
			"\\u00fc\\/"      | \u00FC/
			"{\\"a\\":1}"     | {"a":1}
			""")
	void parseJsonGivesATextWhenTheJsonTextHasOnlyAQuotedText(String json, String text) {
		assertText(text, parseJson(json));
	}

	/** The function reads a number as the function {@code text} gives it: 1e3 is the text 1000. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			parseJson(5)              ; 5
			parseJson(-1.50)          ; -1.50
			parseJson(1e3)            ; 1000
			parseJson({#global.id})   ; 1234567890123
			""")
	void parseJsonGivesTheNumberWhenItReadsANumber(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{"a":1,"a":2}                         ; {"a":2}
			{"a":{"b":1,"b":[]},"a":{"b":2}}      ; {"a":{"b":2}}
			{ "b" : [ 1.50 , 1e3 ], "a" : null }  ; {"b":[1.50,1000],"a":null}
			[9007199254740993, 1E-3]              ; [9007199254740993,0.001]
			"a\\/b"                               ; "a/b"
			""")
	void toJsonGivesTheCompactTextWhenTheValueComesFromAJsonText(String json, String text) {
		assertText(text,
				value("toJson(parseJson({#global.json}))", new FakeRunValues().withValue("{#global.json}", json)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			parseJson(toJson({#global.user})) == {#global.user}    ; true
			parseJson('null') orElse 5                             ; 5
			parseJson('null') exists                               ; false
			parseJson('[]') empty                                  ; true
			parseJson('[1, 5]') contains 5                         ; true
			parseJson('{"id": 1}') == {#global.none} orElse 1      ; false
			toJson(null) orElse 'none'                             ; "null"
			""")
	void valueUsesTheResultOfAFunctionWhenAnOperatorReadsIt(String expression, String json) {
		assertCalculated(json, value(expression, values));
	}

	@Test
	void conditionAndItemsAcceptTheResultOfParseJsonOnlyWhenItHasTheirType() {
		assertAll(() -> assertCalculated("true", condition("parseJson('true')", values)),
				() -> assertFailed(CalculationError.WRONG_RESULT, 0, condition("parseJson('\"true\"')", values)),
				() -> assertCalculated("[1,null]", items("parseJson('[1, null]')", values)),
				() -> assertCalculated("[]", items("parseJson('null')", values)),
				() -> assertFailed(CalculationError.WRONG_RESULT, 0, items("parseJson('{}')", values)));
	}

	/** The same text as a body with a JSON media type is a text for the run, because it is no correct JSON. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", " ", "{", "[1", "\"a", "abc", "True", "NaN", "undefined", "[1,]", "{\"a\":1,}", "{a:1}",
			"{'a':1}", "{\"a\"}", "{\"a\":1}}", "1 2", "[1] [2]", "01", "+1", ".5", "5.", "0x5", "// a\n1",
			"\"a\nb\"", "\"\\x\"", "1e99999999999", "[1e-99999999999]" })
	void parseJsonGivesIncorrectValueWhenTheTextIsNoJsonForABodyToo(String text) {
		assertEquals(new NotReadable(), asABody(text));

		assertFailed(CalculationError.INCORRECT_VALUE, 0, parseJson(text));
	}

	/** The limits are those of a body, so the run reads the same text as a body too. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textsAtALimitOfABody")
	void parseJsonGivesTheValueWhenTheTextIsNotAboveALimitOfABody(String description, String text) throws Exception {
		assertEquals(new JsonText(text), asABody(text));

		assertText(text, onAVirtualThread("toJson(parseJson({#global.json}))", text));
	}

	/** The JSON library has a limit of its own for a name, and a body has none. */
	static Stream<Arguments> textsAtALimitOfABody() {
		return Stream.of(arguments("1,000 levels", textOfListsInEachOther(1000)),
				arguments("1,000 levels of objects", "{\"a\":".repeat(999) + "{}" + "}".repeat(999)),
				arguments("1,000 digits", "[" + "7".repeat(1000) + "]"),
				arguments("1,000 digits with a point", "-1." + "7".repeat(999)),
				arguments("a name with 50,001 characters", "{\"" + "n".repeat(50_001) + "\":1}"));
	}

	/** The message names the limit, and not only the function. A text with very many levels does not fill the stack. */
	@ParameterizedTest(name = "{1}")
	@MethodSource("textsAboveALimitOfABody")
	void parseJsonNamesTheLimitWhenTheTextIsAboveALimitOfABody(ExceededLimit limit, String description, String text,
			String word) throws Exception {
		assertEquals(new AboveLimit(limit), asABody(text));

		CalculationResult<Object> result = onAVirtualThread("parseJson({#global.json})", text);
		assertFailed(CalculationError.ABOVE_LIMIT, 0, result);
		assertMessageHas(result, "`parseJson`", word);
	}

	static Stream<Arguments> textsAboveALimitOfABody() {
		return Stream.of(arguments(ExceededLimit.LEVELS, "1,001 levels", textOfListsInEachOther(1001), "level"),
				arguments(ExceededLimit.LEVELS, "100,000 levels", textOfListsInEachOther(100_000), "level"),
				arguments(ExceededLimit.DIGITS, "1,001 digits", "7".repeat(1001), "digit"),
				arguments(ExceededLimit.DIGITS, "1,001 digits with a point", "[-1." + "7".repeat(1000) + "]", "digit"),
				arguments(ExceededLimit.DIGITS, "a field with 1,001 digits", "{\"a\":" + "7".repeat(1001) + "}",
						"digit"));
	}

	/** A value that a run keeps can have 1,100 levels, and the calculation is on the virtual thread of the node. */
	@Test
	void toJsonAndTextGiveTheTextWhenTheValueHas1100Levels() throws Exception {
		List<Object> deepest = listsInEachOther(1100);
		String text = textOfListsInEachOther(1100);

		assertText(text, onAVirtualThread("toJson({#global.json})", deepest));
		assertText(text, onAVirtualThread("text({#global.json})", deepest));
	}

	/** In the last 2 rows, the list of the expression is 1 level around a value with 1,100 levels. */
	@ParameterizedTest(name = "{0} with {1} levels")
	@CsvSource(delimiter = ';', textBlock = """
			toJson({#global.json})        ; 1101 ; `toJson`
			text({#global.json})          ; 1101 ; `text`
			toJson([{#global.json}])      ; 1100 ; `toJson`
			text([{#global.json}])        ; 1100 ; `text`
			""")
	void toJsonAndTextNameTheLimitWhenTheValueHasMoreThan1100Levels(String expression, int levels, String function)
			throws Exception {
		CalculationResult<Object> result = onAVirtualThread(expression, listsInEachOther(levels));

		assertFailed(CalculationError.ABOVE_LIMIT, 0, result);
		assertMessageHas(result, function, "level");
	}

	private static CalculationResult<Object> parseJson(String text) {
		return value("parseJson({#global.json})", new FakeRunValues().withValue("{#global.json}", text));
	}

	/** @param json the value of the reference <code>{#global.json}</code> */
	private static CalculationResult<Object> onAVirtualThread(String expression, Object json) throws Exception {
		FakeRunValues values = new FakeRunValues().withValue("{#global.json}", json);
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			return nodes.submit(() -> value(expression, values)).get();
		}
	}

	/** @return the JSON text that a run keeps of a body with this text, or why it reads no value in the body */
	private static PathValue asABody(String text) {
		try (KeptBody body = THREADS.keep(ResponseFixture.json(text))) {
			return THREADS.bodyText(body, LIMITS);
		}
	}

}
