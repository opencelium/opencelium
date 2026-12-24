package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.Expression.And;
import io.opencelium.execution.ocel.Expression.FixedWord;
import io.opencelium.execution.ocel.Expression.NumberValue;
import io.opencelium.execution.ocel.Expression.Or;
import io.opencelium.execution.ocel.Expression.OrElse;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.ocel.ExpressionResult.Correct;
import io.opencelium.execution.ocel.ExpressionResult.Incorrect;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An expression has 10,000 characters or less, with the white space around its parts. A character is 1 UTF-16 unit, as
 * in a JavaScript text. An expression has 50 parentheses or less in each other; parentheses one after the other and
 * parentheses in a quoted text do not count. A number has 34 digits or less before and after its point, and its exponent
 * has 4 digits or less; each digit counts, also a zero at the start. An expression above a limit gives the error of the
 * limits, also when it follows the language. For too many characters, the position of the error is 0. For too many
 * parentheses, it is the index of the 51st opening parenthesis in each other. For a number, it is the start of the
 * number. No expression inside the limits, and none above them, fills the stack of the thread.
 */
class ExpressionLimitsTest {

	/** A character of 2 UTF-16 units. */
	private static final String FACE = "\uD83D\uDE00";

	@Test
	void readGivesTheTreeWhenAnExpressionHas10000Characters() {
		assertAll(
				() -> assertEquals(new Correct(new TextValue("a".repeat(9_998))),
						ExpressionReader.read("'" + "a".repeat(9_998) + "'")),
				() -> assertEquals(new Correct(new TextValue(FACE.repeat(4_999))),
						ExpressionReader.read("'" + FACE.repeat(4_999) + "'")),
				() -> assertEquals(new Correct(FixedWord.TRUE), ExpressionReader.read("true" + " ".repeat(9_996))));
	}

	/** The second text has 5,002 code points and 10,002 UTF-16 units. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("expressionsWithTooManyCharacters")
	void readGivesTheErrorOfTheLimitsAtTheStartWhenAnExpressionHasMoreThan10000Characters(String form, String text) {
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 0), ExpressionReader.read(text));
	}

	static Stream<Arguments> expressionsWithTooManyCharacters() {
		return Stream.of(arguments("a text of 10,001 characters", "'" + "a".repeat(9_999) + "'"),
				arguments("a text of 5,000 surrogate pairs", "'" + FACE.repeat(5_000) + "'"),
				arguments("spaces after the value", "true" + " ".repeat(9_997)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("expressionsWith50ParenthesesInEachOther")
	void readGivesATreeWhenAnExpressionHas50ParenthesesInEachOther(String form, String text) {
		assertInstanceOf(Correct.class, ExpressionReader.read(text));
	}

	static Stream<Arguments> expressionsWith50ParenthesesInEachOther() {
		return Stream.of(arguments("only parentheses", nested("(", 50)), arguments("negations", nested("!(", 50)),
				arguments("2 groups of 50", nested("(", 50) + " && " + nested("(", 50)),
				arguments("60 groups one after the other", "(true) && ".repeat(59) + "(true)"),
				arguments("60 parentheses in a quoted text", nested("(", 49) + " == '" + "(".repeat(60) + "'"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("expressionsWithMoreThan50ParenthesesInEachOther")
	void readGivesTheErrorOfTheLimitsAtThe51stParenthesisWhenAnExpressionHasMoreThan50InEachOther(String form,
			String text, int position) {
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, position), ExpressionReader.read(text));
	}

	static Stream<Arguments> expressionsWithMoreThan50ParenthesesInEachOther() {
		return Stream.of(arguments("51 parentheses", nested("(", 51), 50),
				arguments("51 negations", nested("!(", 51), 101),
				arguments("a second group of 51", nested("(", 50) + " && " + nested("(", 51), 158),
				arguments("4,998 parentheses", nested("(", 4_998), 50));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "1234567890123456789012345678901234", "-12345678901234567.12345678901234567",
			"0.000000000000000000000000000000001", "1e9999", "1E-9999", "1e+0001",
			"1234567890123456789012345678901234e9999" })
	void readGivesTheNumberWhenItHas34DigitsAndAnExponentOf4Digits(String text) {
		assertEquals(new Correct(new NumberValue(new BigDecimal(text))), ExpressionReader.read(text));
	}

	/** The minus sign is a part of the number. The last text is a number that a {@link BigDecimal} cannot hold. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("numbersWithTooManyDigits")
	void readGivesTheErrorOfTheLimitsAtTheStartOfTheNumberWhenItHasTooManyDigits(String form, String text,
			int position) {
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, position), ExpressionReader.read(text));
	}

	static Stream<Arguments> numbersWithTooManyDigits() {
		return Stream.of(arguments("35 digits", "12345678901234567890123456789012345", 0),
				arguments("35 digits, some after the point", "1 == -12345678901234567.123456789012345678", 5),
				arguments("35 digits, most of them zeros", "0.0000000000000000000000000000000001", 0),
				arguments("10,000 digits", "1".repeat(10_000), 0),
				arguments("an exponent of 5 digits", "1 == 1e10000", 5),
				arguments("a negative exponent of 5 digits", "1 == -1e-10000", 5),
				arguments("an exponent with a zero at the start", "1e00001", 0),
				arguments("an exponent of 11 digits", "1e99999999999", 0));
	}

	/**
	 * Without 1 part for the full chain, the tree would be as deep as the number of its operators. The first operator
	 * {@code &&} or {@code ||} is at the index 4, and each other one is 6 characters after the one before it.
	 */
	@Test
	void readGivesOnePartWithEachValueWhenAChainFillsTheExpression() {
		List<Integer> starts = IntStream.iterate(4, start -> start + 6).limit(1_666).boxed().toList();

		assertAll(
				() -> assertEquals(new Correct(new And(starts, Collections.nCopies(1_667, FixedWord.TRUE))),
						ExpressionReader.read("true&&".repeat(1_666) + "true")),
				() -> assertEquals(new Correct(new Or(starts, Collections.nCopies(1_667, FixedWord.TRUE))),
						ExpressionReader.read("true||".repeat(1_666) + "true")),
				() -> assertEquals(
						new Correct(new OrElse(Collections.nCopies(1_000, new NumberValue(BigDecimal.ONE)))),
						ExpressionReader.read("1 orElse ".repeat(999) + "1")));
	}

	/** {@code true} in the number of groups, for example {@code ((true))} for 2 groups. */
	private static String nested(String open, int groups) {
		return open.repeat(groups) + "true" + ")".repeat(groups);
	}

}
