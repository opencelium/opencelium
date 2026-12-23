package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.Expression.And;
import io.opencelium.execution.ocel.Expression.Comparison;
import io.opencelium.execution.ocel.Expression.Empty;
import io.opencelium.execution.ocel.Expression.Exists;
import io.opencelium.execution.ocel.Expression.FixedWord;
import io.opencelium.execution.ocel.Expression.Not;
import io.opencelium.execution.ocel.Expression.NumberValue;
import io.opencelium.execution.ocel.Expression.Or;
import io.opencelium.execution.ocel.Expression.OrElse;
import io.opencelium.execution.ocel.Expression.Placeholder;
import io.opencelium.execution.ocel.Expression.Reference;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.ocel.ExpressionResult.Correct;
import io.opencelium.execution.ocel.ExpressionResult.Incorrect;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An expression has values and operators. A value is a reference <code>{#...}</code>, a placeholder <code>{url}</code>, a
 * text in single quotes, a number in the JSON form, {@code true}, {@code false}, {@code null}, or an expression in
 * parentheses. The operators have 4 levels, and level 1 applies first:
 * <ol>
 * <li>{@code orElse}</li>
 * <li>{@code !} before 1 value, the comparisons between 2 values, and {@code exists} and {@code empty} after 1 value.
 * {@code !} directly before a word gives the opposite. An operator of this level cannot follow another one without
 * parentheses.</li>
 * <li>{@code &&}</li>
 * <li>{@code ||}</li>
 * </ol>
 * In a quoted text, {@code \'} gives a quote and {@code \\} gives a backslash, and each brace is text. A quote in a
 * reference or in a placeholder starts no quoted text. Only a space, a tab, a line feed and a carriage return can be
 * between 2 parts, and they are necessary only between 2 words or numbers. Each word is case-sensitive. A number that a
 * {@link BigDecimal} cannot hold is a syntax error at the start of the number, and never an exception.
 * <p>
 * A text with another form gives a syntax error. Its position is the index of the first incorrect character, from 0, or
 * the length of the text for a missing end. A character is 1 UTF-16 unit, as in a JavaScript text.
 */
class ExpressionReaderTest {

	private static final Expression A = new TextValue("a");

	private static final Expression B = new TextValue("b");

	/** The reader gives the place of a reference and does not examine its form, so it also accepts the last 2 forms. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{#global.limit}                                   | 15
			{#global.limit.$.max?}                            | 22
			{#getTickets_1.rs.body.$.result[*]}               | 35
			{#createCI_1.rs.body.$.result[{#loop_1.index}].id} | 50
			{#webhook.body.$['a}b']}                          | 24
			{#webhook.body.$[?(@.state == 'open')].id}        | 42
			{#webhook.body.$.it's}                            | 22
			{#global}                                         | 9
			{#a b = 'c}                                       | 11
			""")
	void readGivesThePlaceOfTheReferenceWhenTheExpressionIsAReference(String text, int end) {
		assertEquals(new Correct(new Reference(0, end)), ExpressionReader.read(text));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{url}       | 5
			{api-key.1} | 11
			{it's}      | 6
			""")
	void readGivesThePlaceOfThePlaceholderWhenTheExpressionIsAPlaceholder(String text, int end) {
		assertEquals(new Correct(new Placeholder(0, end)), ExpressionReader.read(text));
	}

	/** The first text has a character of 2 UTF-16 units. */
	@Test
	void readGivesThePlaceOfEachReferenceAndPlaceholderWhenTheyAreInAnExpression() {
		assertAll(
				() -> assertTree(comparison(ComparisonOperator.EQUAL, new TextValue("\uD83D\uDE00"),
						new Placeholder(8, 13)), "'\uD83D\uDE00' == {url}"),
				() -> assertTree(comparison(ComparisonOperator.EQUAL, new Reference(0, 26), new Placeholder(30, 35)),
						"{#createCI_1.rs.body.$.id} == {url}"),
				() -> assertTree(comparison(ComparisonOperator.EQUAL, new Reference(0, 22), new Reference(26, 41)),
						"{#webhook.body.$.it's} == {#global.limit}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("quotedTexts")
	void readGivesTheCharactersOfTheTextWhenTheExpressionIsAQuotedText(String text, String characters) {
		assertEquals(new Correct(new TextValue(characters)), ExpressionReader.read(text));
	}

	static Stream<Arguments> quotedTexts() {
		return Stream.of(arguments("''", ""), arguments("'open'", "open"), arguments("'it\\'s'", "it's"),
				arguments("'C:\\\\temp'", "C:\\temp"), arguments("'\\\\'", "\\"), arguments("'\\\\\\''", "\\'"),
				arguments("'a \"b\" == (c'", "a \"b\" == (c"), arguments("'{#global.limit}'", "{#global.limit}"),
				arguments("'{##global.limit} {url}'", "{##global.limit} {url}"), arguments("'{#a'", "{#a"),
				arguments("'{my token'", "{my token"), arguments("'\uD83D\uDE00'", "\uD83D\uDE00"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "0", "5", "-1.5", "0.25", "1.50", "12345678901234567890", "1e3", "2E+3", "-7.5e-2" })
	void readGivesTheNumberWhenTheExpressionIsANumberInTheJsonForm(String text) {
		assertEquals(new Correct(new NumberValue(new BigDecimal(text))), ExpressionReader.read(text));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "true, TRUE", "false, FALSE", "null, NULL" })
	void readGivesTheFixedWordWhenTheExpressionIsAFixedWord(String text, FixedWord word) {
		assertEquals(new Correct(word), ExpressionReader.read(text));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "==, EQUAL", "!=, NOT_EQUAL", "<, LESS", "<=, LESS_OR_EQUAL", ">, GREATER", ">=, GREATER_OR_EQUAL",
			"contains, CONTAINS", "startsWith, STARTS_WITH", "endsWith, ENDS_WITH", "like, LIKE", "in, IN" })
	void readGivesTheComparisonWhenAnOperatorIsBetween2Values(String text, ComparisonOperator operator) {
		assertEquals(new Correct(comparison(operator, A, B)), ExpressionReader.read("'a' " + text + " 'b'"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "!contains, CONTAINS", "!startsWith, STARTS_WITH", "!endsWith, ENDS_WITH", "!like, LIKE", "!in, IN" })
	void readGivesTheOppositeWhenAnExclamationMarkIsDirectlyBeforeTheWordOfAComparison(String text,
			ComparisonOperator operator) {
		assertEquals(new Correct(new Not(comparison(operator, A, B))),
				ExpressionReader.read("'a' " + text + " 'b'"));
	}

	@Test
	void readGivesTheOperatorOfOneValueWhenExistsOrEmptyIsAfterAValue() {
		Expression reference = new Reference(0, 15);

		assertAll(() -> assertTree(new Exists(reference), "{#global.limit} exists"),
				() -> assertTree(new Empty(reference), "{#global.limit} empty"),
				() -> assertTree(new Not(new Exists(reference)), "{#global.limit} !exists"),
				() -> assertTree(new Not(new Empty(reference)), "{#global.limit} !empty"));
	}

	@Test
	void readGivesTheOppositeWhenAnExclamationMarkIsBeforeAValue() {
		assertAll(() -> assertTree(new Not(FixedWord.TRUE), "!true"),
				() -> assertTree(new Not(FixedWord.TRUE), "! true"),
				() -> assertTree(new Not(new Placeholder(1, 6)), "!{url}"),
				() -> assertTree(new Not(comparison(ComparisonOperator.EQUAL, FixedWord.TRUE, FixedWord.FALSE)),
						"!(true == false)"),
				() -> assertTree(new Not(new Not(FixedWord.TRUE)), "!(!true)"));
	}

	/**
	 * Each row has operators of 2 levels, and the operator of the lower level gets its values first. Each pair of levels
	 * occurs in the 2 orders. But {@code orElse} takes values only, so {@code !} occurs before {@code orElse} and never
	 * after it.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pairsOfLevels")
	void readGivesTheOperatorOfTheLowerLevelItsValuesFirstWhenAnExpressionHas2Levels(String text, Expression tree) {
		assertEquals(new Correct(tree), ExpressionReader.read(text));
	}

	static Stream<Arguments> pairsOfLevels() {
		Expression yes = FixedWord.TRUE;
		Expression no = FixedWord.FALSE;
		Expression nothing = FixedWord.NULL;
		Expression aIsB = comparison(ComparisonOperator.EQUAL, A, B);
		return Stream.of(
				// 1 and 2
				arguments("'a' == null orElse 'b'",
						comparison(ComparisonOperator.EQUAL, A, new OrElse(List.of(nothing, B)))),
				arguments("null orElse 'a' == 'b'",
						comparison(ComparisonOperator.EQUAL, new OrElse(List.of(nothing, A)), B)),
				arguments("null orElse 'a' exists", new Exists(new OrElse(List.of(nothing, A)))),
				arguments("null orElse 'a' !empty", new Not(new Empty(new OrElse(List.of(nothing, A))))),
				arguments("!null orElse true", new Not(new OrElse(List.of(nothing, yes)))),
				// 1 and 3
				arguments("true && null orElse false", new And(List.of(yes, new OrElse(List.of(nothing, no))))),
				arguments("null orElse false && true", new And(List.of(new OrElse(List.of(nothing, no)), yes))),
				// 1 and 4
				arguments("true || null orElse false", new Or(List.of(yes, new OrElse(List.of(nothing, no))))),
				arguments("null orElse false || true", new Or(List.of(new OrElse(List.of(nothing, no)), yes))),
				// 2 and 3
				arguments("true && 'a' == 'b'", new And(List.of(yes, aIsB))),
				arguments("'a' == 'b' && true", new And(List.of(aIsB, yes))),
				arguments("!true && 'a' exists", new And(List.of(new Not(yes), new Exists(A)))),
				arguments("true && !false", new And(List.of(yes, new Not(no)))),
				// 2 and 4
				arguments("true || 'a' == 'b'", new Or(List.of(yes, aIsB))),
				arguments("'a' == 'b' || true", new Or(List.of(aIsB, yes))),
				arguments("!true || 'a' empty", new Or(List.of(new Not(yes), new Empty(A)))),
				// 3 and 4
				arguments("true || false && null", new Or(List.of(yes, new And(List.of(no, nothing))))),
				arguments("true && false || null", new Or(List.of(new And(List.of(yes, no)), nothing))));
	}

	@Test
	void readGivesTheGroupItsValuesFirstWhenParenthesesAreAroundAnOperatorOfAHigherLevel() {
		Expression yes = FixedWord.TRUE;
		Expression no = FixedWord.FALSE;
		Expression nothing = FixedWord.NULL;

		assertAll(
				() -> assertTree(new OrElse(List.of(comparison(ComparisonOperator.EQUAL, A, B), yes)),
						"('a' == 'b') orElse true"),
				() -> assertTree(new And(List.of(new Or(List.of(yes, no)), nothing)), "(true || false) && null"),
				() -> assertTree(new And(List.of(yes, new Or(List.of(no, nothing)))), "true && (false || null)"),
				() -> assertTree(comparison(ComparisonOperator.EQUAL, comparison(ComparisonOperator.EQUAL, A, B), no),
						"('a' == 'b') == false"),
				() -> assertTree(comparison(ComparisonOperator.EQUAL, new Not(yes), no), "(!true) == false"),
				() -> assertTree(new OrElse(List.of(nothing, new Not(yes))), "null orElse (!true)"),
				() -> assertTree(yes, "((true))"));
	}

	@Test
	void readGivesOnePartWithEachValueWhenTheSameOperatorIsRepeated() {
		Expression yes = FixedWord.TRUE;
		Expression no = FixedWord.FALSE;
		Expression nothing = FixedWord.NULL;

		assertAll(() -> assertTree(new OrElse(List.of(nothing, A, B)), "null orElse 'a' orElse 'b'"),
				() -> assertTree(new And(List.of(yes, no, nothing)), "true && false && null"),
				() -> assertTree(new Or(List.of(yes, no, nothing)), "true || false || null"));
	}

	@Test
	void readGivesTheTreeWhenAnExpressionHasReferencesAndOperatorsOf3Levels() {
		assertTree(
				new Or(List.of(
						new And(List.of(
								comparison(ComparisonOperator.EQUAL, new Reference(0, 22), new TextValue("open")),
								new Not(comparison(ComparisonOperator.CONTAINS, new Reference(36, 57),
										new TextValue("vip"))))),
						new Exists(new Reference(77, 100)))),
				"{#loop_1.item.$.state} == 'open' && {#loop_1.item.$.tags} !contains 'vip'"
						+ " || {#loop_1.item.$.owner?} exists");
	}

	@Test
	void readGivesTheSameTreeWhenOnlyTheWhiteSpaceIsDifferent() {
		Expression oneIsMinusOne = comparison(ComparisonOperator.EQUAL, number("1"), number("-1"));
		Expression aInB = comparison(ComparisonOperator.IN, A, B);

		assertAll(() -> assertTree(oneIsMinusOne, "1 == -1"), () -> assertTree(oneIsMinusOne, "1==-1"),
				() -> assertTree(oneIsMinusOne, " \t\r\n1\t\t==\r\n-1 \t\r\n"),
				() -> assertTree(oneIsMinusOne, "( 1==-1 )"), () -> assertTree(aInB, "'a'in'b'"),
				() -> assertTree(aInB, "('a')in('b')"), () -> assertTree(aInB, "'a'\nin\n'b'"),
				() -> assertTree(new Exists(new Placeholder(0, 5)), "{url}exists"),
				() -> assertTree(new Not(new Empty(new Placeholder(0, 5))), "{url}!empty"),
				() -> assertTree(new Or(List.of(new And(List.of(FixedWord.TRUE, FixedWord.FALSE)), FixedWord.NULL)),
						"true&&false||null"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectCharacters")
	void readGivesASyntaxErrorAtTheFirstIncorrectCharacterWhenTheExpressionDoesNotFollowTheLanguage(String text,
			int position) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, position), ExpressionReader.read(text));
	}

	static Stream<Arguments> incorrectCharacters() {
		return Stream.of(
				// an operator that the language does not have
				arguments("{#global.limit} = 5", 16), arguments("1=2", 1), arguments("1 === 2", 4),
				arguments("1 !== 2", 4), arguments("1 <> 2", 3), arguments("1 => 2", 2), arguments("1 > = 2", 4),
				arguments("true & false", 5), arguments("true | false", 5), arguments("true &&& false", 7),
				arguments("1 + 1", 2), arguments("1 * 2", 2), arguments("{#global.limit} gt 5", 16),
				// a value or an operator at a wrong place
				arguments("1 2", 2), arguments("true false", 5), arguments("'a''b'", 3), arguments("{url}{token}", 5),
				arguments("{url}}", 5), arguments("true (false)", 5), arguments("== 1", 0), arguments("&& true", 0),
				arguments("true && || false", 8), arguments("1 == == 2", 5), arguments("!exists", 1),
				arguments("null orElse !true", 12), arguments("'a' exists orElse 'b'", 11), arguments(")", 0),
				arguments("()", 1), arguments("(true))", 6), arguments("1, 2", 1),
				// no white space between 2 words or between a number and a word
				arguments("1in 2", 1), arguments("trueexists", 0), arguments("null orElsetrue", 5),
				// a value with a wrong form
				arguments("undefined", 0), arguments("\"open\"", 0), arguments("'a\\n'", 3), arguments("\\{url}", 0),
				arguments("{}", 1),
				arguments("01", 1), arguments(".5", 0), arguments("+1", 0), arguments("- 1", 1), arguments("1.a", 2),
				arguments("1.5.2", 3), arguments("0x1F", 1), arguments("$.id", 0));
	}

	/**
	 * The minus sign is a part of the number. Each exponent is outside the range of a {@link BigDecimal}, and the last 3
	 * are directly outside it. The digits after the point count for the range, so the last exponent is permitted only
	 * without them.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "1e99999999999, 0", "1 == 1e-99999999999, 5", "1 == -1e99999999999, 5", "1e2147483649, 0",
			"1e-2147483648, 0", "1.5e-2147483647, 0" })
	void readGivesASyntaxErrorAtTheStartOfTheNumberWhenItsExponentIsOutsideTheRange(String text, int position) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, position), ExpressionReader.read(text));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "!true == false, 6", "1 == 2 == 3, 7", "1 < 2 < 3, 6", "1 in 2 !in 3, 7", "!true exists, 6",
			"!(true) == false, 8", "{url} exists empty, 13", "{url} exists == true, 13", "!!true, 1",
			"true == !false, 8", "1 == 2 orElse 3 != 4, 16", "true && 1 < 2 < 3, 14" })
	void readGivesASyntaxErrorAtTheSecondOperatorWhen2OperatorsOfLevel2HaveNoParentheses(String text, int position) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, position), ExpressionReader.read(text));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("missingEnds")
	void readGivesASyntaxErrorAtTheLengthOfTheTextWhenTheEndIsMissing(String text, int length) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, length), ExpressionReader.read(text));
	}

	static Stream<Arguments> missingEnds() {
		return Stream.of(arguments("", 0), arguments(" \t\r\n", 4), arguments("1 ==", 4), arguments("1 == ", 5),
				arguments("true &&", 7), arguments("true ||", 7), arguments("1 orElse", 8), arguments("1 !in", 5),
				arguments("!", 1), arguments("(", 1), arguments("(1 == 2 && (true)", 17), arguments("'open", 5),
				arguments("'", 1), arguments("'it\\'", 5), arguments("'a\\", 3), arguments("{#global.limit", 14),
				arguments("{#webhook.body.$['a}", 20), arguments("{#", 2), arguments("{url", 4), arguments("{", 1),
				arguments("-", 1), arguments("1.", 2), arguments("1e+", 3), arguments("'\uD83D\uDE00", 3));
	}

	/** The character before the incorrect one has 2 UTF-16 units, so its code points give another position. */
	@Test
	void readCountsUtf16UnitsWhenACharacterBeforeTheErrorIsASurrogatePair() {
		assertAll(
				() -> assertEquals(new Incorrect(ExpressionError.SYNTAX, 5),
						ExpressionReader.read("'\uD83D\uDE00' = 5")),
				() -> assertEquals(new Incorrect(ExpressionError.SYNTAX, 0), ExpressionReader.read("\uD83D\uDE00")));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "True, 0", "NULL, 0", "1 IN 2, 2", "1 ORELSE 2, 2", "1 Exists, 2" })
	void readGivesASyntaxErrorAtTheWordWhenAWordHasOtherCapitalLetters(String text, int position) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, position), ExpressionReader.read(text));
	}

	@Test
	void readGivesASyntaxErrorAtTheCharacterWhenAnotherWhiteSpaceCharacterIsBetween2Parts() {
		assertAll(
				() -> assertEquals(new Incorrect(ExpressionError.SYNTAX, 1), ExpressionReader.read("1\u00A0== 2")),
				() -> assertEquals(new Incorrect(ExpressionError.SYNTAX, 1), ExpressionReader.read("1\f== 2")),
				() -> assertEquals(new Incorrect(ExpressionError.SYNTAX, 0), ExpressionReader.read("\u20031")));
	}

	/**
	 * A word without a space before a number, an escaped reference and an incorrect item name outside a quoted text, and
	 * an exclamation mark that is not directly before a word of level 2. The first incorrect character can be the start of
	 * the wrong part or the character in it that makes it wrong, so a row has the 2 as the first and the last index.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "1 orElse2, 2, 8", "{##global.limit}, 0, 2", "1 == {##url}, 5, 7", "{my token}, 0, 3", "{a{b}, 0, 2",
			"1 ! in 2, 2, 3", "1 !orElse 2, 2, 3", "1 !< 2, 2, 3", "true !&& false, 5, 6" })
	void readGivesASyntaxErrorInsideTheWrongPartWhenAPartOfTheExpressionHasAWrongForm(String text, int first,
			int last) {
		Incorrect incorrect = assertInstanceOf(Incorrect.class, ExpressionReader.read(text));

		assertEquals(ExpressionError.SYNTAX, incorrect.error());
		assertTrue(incorrect.position() >= first && incorrect.position() <= last,
				() -> "the position " + incorrect.position() + " is not from " + first + " to " + last);
	}

	/** The reader has no lists, functions and patterns, so a workflow with one of them is not saved. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			['a', 'b']      | 0
			lower('A')      | 0
			'a' matches 'b' | 4
			""")
	void readGivesASyntaxErrorWhenTheExpressionHasAListAFunctionOrAPattern(String text, int position) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, position), ExpressionReader.read(text));
	}

	/** A text of a node can be a credential, and an exception or a log line can show a result. */
	@Test
	void readShowsNoPartOfTheExpressionInTheTextFormOfTheResult() {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		ExpressionResult correct = ExpressionReader
			.read("'MARKER' == {MARKER} && {#MARKER.rs.body.$} orElse 'MARKER' exists || 8412750936 empty"
				.replace("MARKER", marker));
		ExpressionResult incorrect = ExpressionReader.read("'MARKER' = 1".replace("MARKER", marker));

		assertInstanceOf(Correct.class, correct);
		assertFalse(correct.toString().contains(marker), "the text form of the tree has the marker");
		assertFalse(correct.toString().contains("8412750936"), "the text form of the tree has the number");
		assertInstanceOf(Incorrect.class, incorrect);
		assertFalse(incorrect.toString().contains(marker), "the text form of the error has the marker");
	}

	private static void assertTree(Expression tree, String text) {
		assertEquals(new Correct(tree), ExpressionReader.read(text));
	}

	private static Expression comparison(ComparisonOperator operator, Expression left, Expression right) {
		return new Comparison(operator, left, right);
	}

	private static Expression number(String digits) {
		return new NumberValue(new BigDecimal(digits));
	}

}
