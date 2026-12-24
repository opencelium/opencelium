package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.Expression.Comparison;
import io.opencelium.execution.ocel.Expression.Empty;
import io.opencelium.execution.ocel.Expression.FixedWord;
import io.opencelium.execution.ocel.Expression.FunctionCall;
import io.opencelium.execution.ocel.Expression.ListValue;
import io.opencelium.execution.ocel.Expression.Not;
import io.opencelium.execution.ocel.Expression.NumberValue;
import io.opencelium.execution.ocel.Expression.OrElse;
import io.opencelium.execution.ocel.Expression.Placeholder;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.ocel.ExpressionResult.Correct;
import io.opencelium.execution.ocel.ExpressionResult.Incorrect;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A list, for example {@code ['open', 'new']}, and a function, for example {@code lower('A')}, are values of an
 * expression. Each element of a list and each argument of a function is an expression, and a comma is between 2 of them.
 * A list can have no element.
 * <p>
 * There are 23 functions, and each of them has a fixed number of arguments. Only {@code concat} has 2 arguments or more.
 * An unknown function and a wrong number of arguments give the error of the functions, and its position is the start of
 * the function. The name of a function is case-sensitive.
 * <p>
 * Another incorrect list or function gives a syntax error at the first incorrect character, or at the length of the text
 * for a missing end. Lists, functions and parentheses count together for the limit of 50 in each other. For the first one
 * above the limit, the position of the error is its start.
 * <p>
 * Each list in the tree has the index of its opening bracket, and each function has the index of its name, so that an
 * error of a calculation can name the place.
 */
class ExpressionFunctionTest {

	private static final Expression A = new TextValue("a");

	private static final Expression B = new TextValue("b");

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			number('5')                      | NUMBER      | 1
			text(5)                          | TEXT        | 1
			boolean('true')                  | BOOLEAN     | 1
			type({url})                      | TYPE        | 1
			lower('A')                       | LOWER       | 1
			upper('a')                       | UPPER       | 1
			trim(' a ')                      | TRIM        | 1
			replace('a-b', '-', '+')         | REPLACE     | 3
			concat('a', 'b')                 | CONCAT      | 2
			concat('a', 'b', 'c')            | CONCAT      | 3
			concat('a', 'b', 'c', 'd', 'e')  | CONCAT      | 5
			split('a,b', ',')                | SPLIT       | 2
			join(['a', 'b'], ',')            | JOIN        | 2
			length('abc')                    | LENGTH      | 1
			first(['a', 'b'])                | FIRST       | 1
			last(['a', 'b'])                 | LAST        | 1
			compact(['a', null])             | COMPACT     | 1
			unique(['a', 'a'])               | UNIQUE      | 1
			flatten([['a'], 'b'])            | FLATTEN     | 1
			sum([1, 2])                      | SUM         | 1
			entries({#webhook.body.$})       | ENTRIES     | 1
			parseJson('{"a": [1, 2]}')       | PARSE_JSON  | 1
			toJson(['a'])                    | TO_JSON     | 1
			base64('a')                      | BASE64      | 1
			fromBase64('YQ==')               | FROM_BASE64 | 1
			""")
	void readGivesTheFunctionWithItsArgumentsWhenTheNumberOfArgumentsIsCorrect(String text,
			ExpressionFunction function, int arguments) {
		FunctionCall call = assertInstanceOf(FunctionCall.class, treeOf(text));

		assertEquals(function, call.function());
		assertEquals(arguments, call.arguments().size());
	}

	@Test
	void readGivesTheArgumentsInTheOrderOfTheTextWhenTheyAreExpressions() {
		assertAll(
				() -> assertTree(call(0, ExpressionFunction.REPLACE, A, B, new OrElse(List.of(FixedWord.NULL, A))),
						"replace('a', 'b', null orElse 'a')"),
				() -> assertTree(
						call(0, ExpressionFunction.CONCAT, call(7, ExpressionFunction.LOWER, A),
								new Placeholder(19, 24), B),
						"concat(lower('a'), {url}, 'b')"),
				() -> assertTree(call(0, ExpressionFunction.TEXT, comparison(9, ComparisonOperator.EQUAL, A, B)),
						"text('a' == 'b')"),
				() -> assertTree(call(0, ExpressionFunction.LENGTH, list(7, A, B)), "length(['a', 'b'])"));
	}

	@Test
	void readGivesTheElementsInTheOrderOfTheTextWhenTheExpressionIsAList() {
		assertAll(() -> assertTree(list(0), "[]"), () -> assertTree(list(0, A), "['a']"),
				() -> assertTree(list(0, A, B), "['a', 'b']"),
				() -> assertTree(list(0, number("1"), FixedWord.TRUE, FixedWord.NULL, new Placeholder(16, 21)),
						"[1, true, null, {url}]"),
				() -> assertTree(list(0, list(1, A), list(8), list(12, list(13, B))), "[['a'], [], [['b']]]"),
				() -> assertTree(
						list(0, comparison(5, ComparisonOperator.EQUAL, A, B), new OrElse(List.of(FixedWord.NULL, A)),
								call(30, ExpressionFunction.LOWER, B)),
						"['a' == 'b', null orElse 'a', lower('b')]"));
	}

	@Test
	void readGivesTheOperatorItsValuesWhenAValueIsAListOrAFunction() {
		assertAll(
				() -> assertTree(
						comparison(11, ComparisonOperator.IN, call(0, ExpressionFunction.LOWER, new TextValue("A")),
								list(14, A, B)),
						"lower('A') in ['a', 'b']"),
				() -> assertTree(new Not(4, comparison(4, ComparisonOperator.IN, A, list(8, B))), "'a' !in ['b']"),
				() -> assertTree(new Empty(3, list(0)), "[] empty"),
				() -> assertTree(new OrElse(List.of(call(0, ExpressionFunction.FIRST, list(6, A)), B)),
						"first(['a']) orElse 'b'"),
				() -> assertTree(new Not(0, call(1, ExpressionFunction.BOOLEAN, A)), "!boolean('a')"));
	}

	@Test
	void readGivesTheSamePartsWithOtherStartsWhenOnlyTheWhiteSpaceInAListOrAFunctionIsDifferent() {
		assertAll(() -> assertTree(aInTheList(4, 7), "'a' in ['a', 'b']"),
				() -> assertTree(aInTheList(3, 5), "'a'in['a','b']"),
				() -> assertTree(aInTheList(4, 7), "'a' in [\t'a'\r\n,\n'b' ]"),
				() -> assertTree(list(0), "[ \n ]"),
				() -> assertTree(call(0, ExpressionFunction.LOWER, A), "lower( \t'a'\r\n)"),
				() -> assertTree(call(0, ExpressionFunction.CONCAT, A, B), "concat('a','b')"),
				() -> assertTree(
						comparison(10, ComparisonOperator.EQUAL, call(0, ExpressionFunction.LOWER, A),
								call(12, ExpressionFunction.LOWER, A)),
						"lower('a')==lower('a')"));
	}

	/** White space can be between the name and the parenthesis. Without a parenthesis, a word is not a function. */
	@Test
	void readGivesTheFunctionOnlyWhenAParenthesisIsAfterItsName() {
		Expression lowerA = call(0, ExpressionFunction.LOWER, A);

		assertAll(() -> assertTree(lowerA, "lower ('a')"), () -> assertTree(lowerA, "lower\t\r\n('a')"),
				() -> assertEquals(new Incorrect(ExpressionError.FUNCTION, 7),
						ExpressionReader.read("'a' == lowercase ('A')")),
				() -> assertEquals(new Incorrect(ExpressionError.SYNTAX, 0), ExpressionReader.read("lower")),
				() -> assertEquals(new Incorrect(ExpressionError.SYNTAX, 0), ExpressionReader.read("lower == 'a'")),
				() -> assertEquals(new Incorrect(ExpressionError.SYNTAX, 4), ExpressionReader.read("true(1)")));
	}

	/** The function is after 7 other characters, so that its start is not the start of the expression. */
	@ParameterizedTest(name = "{0} with {1} and with {2} arguments")
	@CsvSource({ "number, 0, 2", "text, 0, 2", "boolean, 0, 2", "type, 0, 2", "lower, 0, 2", "upper, 0, 2",
			"trim, 0, 2", "replace, 2, 4", "split, 1, 3", "join, 1, 3", "length, 0, 2", "first, 0, 2", "last, 0, 2",
			"compact, 0, 2", "unique, 0, 2", "flatten, 0, 2", "sum, 0, 2", "entries, 0, 2", "parseJson, 0, 2",
			"toJson, 0, 2", "base64, 0, 2", "fromBase64, 0, 2" })
	void readGivesTheErrorOfTheFunctionsAtTheStartOfTheFunctionWhenItHas1ArgumentLessOr1More(String name, int less,
			int more) {
		assertAll(
				() -> assertEquals(new Incorrect(ExpressionError.FUNCTION, 7),
						ExpressionReader.read("'b' == " + textOfACall(name, less))),
				() -> assertEquals(new Incorrect(ExpressionError.FUNCTION, 7),
						ExpressionReader.read("'b' == " + textOfACall(name, more))));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "'b' == concat()", "'b' == concat('a')" })
	void readGivesTheErrorOfTheFunctionsAtTheStartOfTheFunctionWhenConcatHasLessThan2Arguments(String text) {
		assertEquals(new Incorrect(ExpressionError.FUNCTION, 7), ExpressionReader.read(text));
	}

	/** The last text has a character of 2 UTF-16 units before the function. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			lowercase('A') == 'a'                | 0
			now()                                | 0
			Lower('A') == 'a'                    | 0
			LOWER('A') == 'a'                    | 0
			'1' == parseJSON('1')                | 7
			lower(lowercase('A'))                | 6
			['a', lowercase('A')]                | 6
			true && lowercase('A') == 'a'        | 8
			'\uD83D\uDE00' == lowercase('A')     | 8
			""")
	void readGivesTheErrorOfTheFunctionsAtTheStartOfTheFunctionWhenItsNameIsUnknown(String text, int position) {
		assertEquals(new Incorrect(ExpressionError.FUNCTION, position), ExpressionReader.read(text));
	}

	/** After a comma, an element or an argument is necessary. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			['a',]                 | 5
			['a', ]                | 6
			[,'a']                 | 1
			['a',,'b']             | 5
			['a' 'b']              | 5
			['a'; 'b']             | 4
			['a')                  | 4
			['a']]                 | 5
			['a'], 'b'             | 5
			['a'] ['b']            | 6
			['a' = 'b']            | 5
			['a', \"b\"]           | 6
			lower('a',)            | 10
			lower(,'a')            | 6
			lower('a' 'b')         | 10
			lower('a'))            | 10
			lower('a']             | 9
			lower('a' = 'b')       | 10
			lower(['a')            | 10
			lower('a') 'b'         | 11
			""")
	void readGivesASyntaxErrorAtTheFirstIncorrectCharacterWhenAListOrAFunctionDoesNotFollowTheLanguage(String text,
			int position) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, position), ExpressionReader.read(text));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("missingEnds")
	void readGivesASyntaxErrorAtTheLengthOfTheTextWhenTheEndOfAListOrAFunctionIsMissing(String text, int length) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, length), ExpressionReader.read(text));
	}

	static Stream<Arguments> missingEnds() {
		return Stream.of(arguments("[", 1), arguments("['a'", 4), arguments("['a',", 5), arguments("['a', 'b'", 9),
				arguments("[['a']", 6), arguments("lower(", 6), arguments("lower('a'", 9),
				arguments("concat('a', ", 12), arguments("replace('a', 'b', 'c'", 21));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("expressionsWith50PartsInEachOther")
	void readGivesATreeWhenAnExpressionHas50ListsFunctionsAndParenthesesInEachOther(String form, String text) {
		assertInstanceOf(Correct.class, ExpressionReader.read(text));
	}

	static Stream<Arguments> expressionsWith50PartsInEachOther() {
		return Stream.of(arguments("50 lists", "[".repeat(50) + "]".repeat(50)),
				arguments("50 functions", "lower(".repeat(50) + "'a'" + ")".repeat(50)),
				arguments("17 parentheses, 17 lists and 16 functions",
						"([lower(".repeat(16) + "(['a'])" + ")])".repeat(16)),
				arguments("61 lists and 60 functions one after the other in 1 list",
						"[" + "['a'], lower('a'), ".repeat(60) + "['a']]"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("expressionsWithMoreThan50PartsInEachOther")
	void readGivesTheErrorOfTheLimitsAtTheStartOfThe51stPartWhenAnExpressionHasMoreThan50InEachOther(String form,
			String text, int position) {
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, position), ExpressionReader.read(text));
	}

	static Stream<Arguments> expressionsWithMoreThan50PartsInEachOther() {
		return Stream.of(arguments("51 lists", "[".repeat(51) + "]".repeat(51), 50),
				arguments("51 functions", "lower(".repeat(51) + "'a'" + ")".repeat(51), 300),
				arguments("17 parentheses, 17 lists and 17 functions",
						"([lower(".repeat(17) + "'a'" + ")])".repeat(17), 130),
				arguments("a list in 50 parentheses", "(".repeat(50) + "[]" + ")".repeat(50), 50),
				arguments("a function in 50 lists", "[".repeat(50) + "lower('a')" + "]".repeat(50), 50),
				arguments("parentheses in 50 functions", "lower(".repeat(50) + "('a')" + ")".repeat(50), 300),
				arguments("5,000 lists", "[".repeat(5_000) + "]".repeat(5_000), 50));
	}

	/** A tree does not change after the read, so more than 1 thread can use it. */
	@Test
	void aListAndAFunctionKeepTheirValuesWhenTheListOfTheCallerChanges() {
		List<Expression> values = new ArrayList<>(List.of(A));
		ListValue list = new ListValue(0, values);
		FunctionCall call = new FunctionCall(0, ExpressionFunction.LOWER, values);

		values.add(B);

		assertAll(() -> assertEquals(List.of(A), list.elements()), () -> assertEquals(List.of(A), call.arguments()),
				() -> assertThrows(UnsupportedOperationException.class, () -> list.elements().add(B)),
				() -> assertThrows(UnsupportedOperationException.class, () -> call.arguments().add(B)));
	}

	/** A text of a node can be a credential, and an exception or a log line can show a result. */
	@Test
	void readShowsNoPartOfTheExpressionInTheTextFormOfTheResultWhenItHasAListOrAFunction() {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		ExpressionResult correct = ExpressionReader
			.read("lower('MARKER') in ['MARKER', {MARKER}, {#MARKER.rs.body.$}, 8412750936]".replace("MARKER", marker));
		ExpressionResult incorrect = ExpressionReader.read("MARKER('MARKER')".replace("MARKER", marker));

		assertInstanceOf(Correct.class, correct);
		assertFalse(correct.toString().contains(marker), "the text form of the tree has the marker");
		assertFalse(correct.toString().contains("8412750936"), "the text form of the tree has the number");
		assertEquals(new Incorrect(ExpressionError.FUNCTION, 0), incorrect);
		assertFalse(incorrect.toString().contains(marker), "the text form of the error has the marker");
	}

	/** The text of a function with the number of arguments, for example {@code split('a', 'a', 'a')} for 3. */
	private static String textOfACall(String name, int arguments) {
		return name + "(" + String.join(", ", Collections.nCopies(arguments, "'a'")) + ")";
	}

	private static void assertTree(Expression tree, String text) {
		assertEquals(new Correct(tree), ExpressionReader.read(text));
	}

	private static Expression treeOf(String text) {
		return assertInstanceOf(Correct.class, ExpressionReader.read(text)).tree();
	}

	/** @param start the index of the opening bracket */
	private static Expression list(int start, Expression... elements) {
		return new ListValue(start, List.of(elements));
	}

	/** @param start the index of the name of the function */
	private static Expression call(int start, ExpressionFunction function, Expression... arguments) {
		return new FunctionCall(start, function, List.of(arguments));
	}

	/** @param start the index of the operator */
	private static Expression comparison(int start, ComparisonOperator operator, Expression left, Expression right) {
		return new Comparison(start, operator, left, right);
	}

	private static Expression aInTheList(int start, int startOfTheList) {
		return comparison(start, ComparisonOperator.IN, A, list(startOfTheList, A, B));
	}

	private static Expression number(String digits) {
		return new NumberValue(new BigDecimal(digits));
	}

}
