package io.opencelium.execution.ocel;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.Expression.And;
import io.opencelium.execution.ocel.Expression.FixedWord;
import io.opencelium.execution.ocel.Expression.ListValue;
import io.opencelium.execution.ocel.Expression.Matches;
import io.opencelium.execution.ocel.Expression.Not;
import io.opencelium.execution.ocel.Expression.OrElse;
import io.opencelium.execution.ocel.Expression.TextValue;
import io.opencelium.execution.ocel.ExpressionResult.Correct;
import io.opencelium.execution.ocel.ExpressionResult.Incorrect;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A pattern is 1 quoted text directly after the operator {@code matches} or {@code !matches}. In it, {@code \'} gives a
 * quote and {@code \\} gives a backslash, the same as in each quoted text. The text after this change is a regular
 * expression of the RE2 syntax, which has no look-ahead, no look-behind and no back-reference. An incorrect regular
 * expression, and another value after the operator, give the error of the patterns.
 * <p>
 * A pattern has 1,000 characters or less without its quotes and after the change of its backslashes. The patterns of 1
 * expression, or of several expressions with the same counter, have 10,000 characters or less and a size of 50,000 or
 * less together. The size is the number of parts after each repetition is written out, for example 10 for
 * {@code (abc){2}}: 3 characters, and the start and the end of the group, 2 times. A pattern above one of these limits
 * gives the error of the limits, also when it does not have the RE2 syntax. The patterns of an incorrect expression count
 * too.
 * <p>
 * The position of each of these errors is the start of the value after the operator. For a pattern, this is its opening
 * quote. The operator in the tree has its own start, so that an error of a calculation can name the place.
 */
class ExpressionPatternTest {

	private static final Expression A = new TextValue("a");

	/** A size of exactly 50,000. */
	private static final String FULL_SIZE = "'a' matches '(a{48}){1000}'";

	/** The pattern is as the text of the expression has it, before the change of its backslashes. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "srv-[0-9]+", "srv-\\\\d+", "\\\\(", "\\\\\\\\", "it\\'s", "^(?i)srv|db$", "(?P<name>a)b",
			"[a-c]{2,5}?", "\\\\pL+" })
	void readGivesTheOperatorWithItsValueWhenThePatternHasTheRe2Syntax(String pattern) {
		assertEquals(A, matchesOf("'a' matches '" + pattern + "'").value());
	}

	/** The first alternative of the last pattern agrees with the start of the text, and the second one with all of it. */
	@Test
	void readGivesAPatternForTheFullTextWhenThePatternIsCorrect() {
		PreparedPattern server = matchesOf("'a' matches 'srv-\\\\d+'").pattern();
		PreparedPattern alternatives = matchesOf("'a' matches 'a|ab'").pattern();

		assertAll(() -> assertTrue(server.isFullMatch("srv-1"), "srv-1 is no match"),
				() -> assertTrue(server.isFullMatch("srv-42"), "srv-42 is no match"),
				() -> assertFalse(server.isFullMatch("xsrv-1"), "xsrv-1 is a match"),
				() -> assertFalse(server.isFullMatch("srv-1x"), "srv-1x is a match"),
				() -> assertFalse(server.isFullMatch(""), "the empty text is a match"),
				() -> assertTrue(alternatives.isFullMatch("a"), "a is no match"),
				() -> assertTrue(alternatives.isFullMatch("ab"), "ab is no match"),
				() -> assertFalse(alternatives.isFullMatch("abc"), "abc is a match"));
	}

	/** A text can count the characters that the comparison reads, so it is not always a {@link String}. */
	@Test
	void isFullMatchGivesTheResultOfTheFullTextWhenTheTextIsNoString() {
		PreparedPattern server = matchesOf("'a' matches 'srv-\\\\d+'").pattern();

		assertAll(() -> assertTrue(server.isFullMatch(new StringBuilder("srv-42")), "srv-42 is no match"),
				() -> assertFalse(server.isFullMatch(new StringBuilder("xsrv-1")), "xsrv-1 is a match"),
				() -> assertFalse(server.isFullMatch(new StringBuilder("srv-1x")), "srv-1x is a match"));
	}

	/** Nothing outside a comparison can stop it, so a text must be able to end it before its last character. */
	@Test
	void isFullMatchLetsTheExceptionPassWhenTheTextGivesNoMoreCharacters() {
		PreparedPattern pattern = matchesOf("'a' matches '[ab]*a[ab]{200}'").pattern();
		EndedTextException ended = new EndedTextException();

		assertSame(ended, assertThrowsExactly(EndedTextException.class,
				() -> pattern.isFullMatch(new TextWithAnEnd(1_000_000, 1_000, ended))));
	}

	/**
	 * All rounds of a LOOP use 1 pattern, and each comparison at the same time as others can leave its memory there. The
	 * library uses the memory in the pattern again, so a second comparison that needs new memory shows that the first one
	 * left none. The 2 queues of this pattern need approximately 0.5 MB, and all other objects some KB.
	 */
	@Test
	void isFullMatchKeepsNoMemoryInThePatternWhenItEnds() {
		ThreadMXBean jvm = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		PreparedPattern pattern = matchesOf("'a' matches '[ab]*a([ab]{100}){200}'").pattern();
		pattern.isFullMatch("a");

		long before = jvm.getCurrentThreadAllocatedBytes();
		pattern.isFullMatch("a");
		long allocated = jvm.getCurrentThreadAllocatedBytes() - before;

		assertTrue(allocated > 400_000, () -> "the second comparison needed only " + allocated + " bytes");
	}

	/**
	 * The folder has 4 backslashes in the expression and 2 in the regular expression, which stand for 1 in a text.
	 * Between {@code \Q} and {@code \E}, each character is text, so a backslash that is still before the quote would be a
	 * part of it.
	 */
	@Test
	void readGivesAPatternWithoutTheEscapesOfTheQuotedTextWhenItHasAQuoteOrABackslash() {
		PreparedPattern folder = matchesOf("'a' matches 'C:\\\\\\\\temp'").pattern();
		PreparedPattern quote = matchesOf("'a' matches '\\\\Qit\\'s\\\\E'").pattern();

		assertAll(() -> assertTrue(folder.isFullMatch("C:\\temp"), "the text with 1 backslash is no match"),
				() -> assertFalse(folder.isFullMatch("C:\\\\temp"), "the text with 2 backslashes is a match"),
				() -> assertTrue(quote.isFullMatch("it's"), "the text with a quote is no match"),
				() -> assertFalse(quote.isFullMatch("it\\'s"), "the text with a backslash is a match"));
	}

	@Test
	void readGivesTheOppositeWhenAnExclamationMarkIsDirectlyBeforeMatches() {
		Not opposite = assertInstanceOf(Not.class, treeOf("'a' !matches '[0-9]+'"));

		assertEquals(A, assertInstanceOf(Matches.class, opposite.value()).value());
	}

	/** The {@code !} is a part of its operator, so the 2 parts of the tree have the same start. */
	@Test
	void readGivesTheStartOfTheOperatorWhenItIsMatchesOrItsOpposite() {
		Not opposite = assertInstanceOf(Not.class, treeOf("('a') !matches 'b'"));

		assertAll(() -> assertEquals(4, matchesOf("'a' matches 'b'").start()),
				() -> assertEquals(3, matchesOf("'a'matches'b'").start()), () -> assertEquals(6, opposite.start()),
				() -> assertEquals(6, assertInstanceOf(Matches.class, opposite.value()).start()));
	}

	@Test
	void readGivesMatchesTheLevelOfTheOtherComparisonsWhenAnExpressionHasMoreThan1Level() {
		And conditions = assertInstanceOf(And.class, treeOf("null orElse 'a' matches 'b' && true"));
		ListValue list = assertInstanceOf(ListValue.class, treeOf("[('a') matches 'b', 'a' matches 'c']"));

		assertEquals(2, conditions.conditions().size());
		assertEquals(new OrElse(List.of(FixedWord.NULL, A)),
				assertInstanceOf(Matches.class, conditions.conditions().getFirst()).value());
		assertEquals(FixedWord.TRUE, conditions.conditions().getLast());
		assertEquals(2, list.elements().size());
		for (Expression element : list.elements()) {
			assertEquals(A, assertInstanceOf(Matches.class, element).value());
		}
	}

	@Test
	void readGivesTheOperatorWhenNoWhiteSpaceIsAroundMatches() {
		assertAll(() -> assertEquals(A, matchesOf("'a'matches'b'").value()),
				() -> assertEquals(A, matchesOf("'a'\n matches\t'b' ").value()));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			'a' matches {#global.pattern}     | 12
			'a' !matches {#global.pattern}    | 13
			'a' matches {url}                 | 12
			'a' matches lower('b')            | 12
			'a' matches ['b']                 | 12
			'a' matches ('b')                 | 12
			'a' matches 5                     | 12
			'a' matches null                  | 12
			""")
	void readGivesTheErrorOfThePatternsAtTheStartOfTheValueWhenNoQuotedTextIsAfterMatches(String text, int position) {
		assertEquals(new Incorrect(ExpressionError.PATTERN, position), ExpressionReader.read(text));
	}

	/** The last 2 texts are correct regular expressions before the change of the 2 backslashes to 1, and not after it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "srv-[0-9", "(a", "a)", "a{2})){3}", "*", "a**", "a{2}{3}", "a{5,2}", "[z-a]",
			"(?=a)", "(?!a)", "(?<=a)b", "(?<!a)b", "(a)\\\\1", "\\\\", "a\\\\" })
	void readGivesTheErrorOfThePatternsAtTheStartOfThePatternWhenItDoesNotHaveTheRe2Syntax(String pattern) {
		assertEquals(new Incorrect(ExpressionError.PATTERN, 12),
				ExpressionReader.read("'a' matches '" + pattern + "'"));
	}

	/** The first text of the second expression has a character of 2 UTF-16 units. */
	@Test
	void readGivesTheStartOfTheIncorrectPatternWhenOtherPartsAreBeforeIt() {
		assertAll(
				() -> assertEquals(new Incorrect(ExpressionError.PATTERN, 37),
						ExpressionReader.read("'a' matches '[a]' && ('b' !matches   '[b')")),
				() -> assertEquals(new Incorrect(ExpressionError.PATTERN, 13),
						ExpressionReader.read("'\uD83D\uDE00' matches '['")));
	}

	/** In a pattern too, only a quote and a backslash can be after a backslash. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			'a' matches                     | 11
			'a' matches 'b                  | 14
			'a' matches '\\d+'              | 14
			'a' matches 'b' 'c'             | 16
			'a' matches 'b')                | 15
			'a' matches 'b' == true         | 16
			'a' matches 'b' matches 'c'     | 16
			'a' matches 'b' exists          | 16
			""")
	void readGivesASyntaxErrorAtTheFirstIncorrectCharacterWhenTheTextAtAPatternDoesNotFollowTheLanguage(
			String text, int position) {
		assertEquals(new Incorrect(ExpressionError.SYNTAX, position), ExpressionReader.read(text));
	}

	/** The operator {@code orElse} applies first, so the value after {@code matches} is not 1 quoted text. */
	@Test
	void readGivesTheErrorOfThePatternsAtTheStartOfTheValueWhenOrElseIsAfterTheQuotedText() {
		assertEquals(new Incorrect(ExpressionError.PATTERN, 12), ExpressionReader.read("'a' matches 'b' orElse 'c'"));
	}

	@Test
	void readGivesTheErrorOfTheLimitsAtTheStartOfThePatternWhenItHasMoreThan1000Characters() {
		assertAll(() -> assertEquals(A, matchesOf("'a' matches '" + "a".repeat(1_000) + "'").value()),
				() -> assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
						ExpressionReader.read("'a' matches '" + "a".repeat(1_001) + "'")));
	}

	/** Each character is a surrogate pair, so 501 of them have 1,002 UTF-16 units and only 501 code points. */
	@Test
	void readCounts2CharactersForASurrogatePairWhenAPatternHasSurrogatePairs() {
		assertAll(() -> assertEquals(A, matchesOf("'a' matches '" + "\uD83D\uDE00".repeat(500) + "'").value()),
				() -> assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
						ExpressionReader.read("'a' matches '" + "\uD83D\uDE00".repeat(501) + "'")));
	}

	/** In the text of the expression, each pattern has more characters: a backslash and a quote have 2 there. */
	@Test
	void readCountsTheCharactersAfterTheChangeOfTheBackslashesWhenAPatternHas1000Characters() {
		assertAll(() -> assertEquals(A, matchesOf("'a' matches '" + "\\\\d".repeat(500) + "'").value()),
				() -> assertEquals(A, matchesOf("'a' matches '" + "\\'".repeat(1_000) + "'").value()),
				() -> assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
						ExpressionReader.read("'a' matches '" + "\\\\d".repeat(500) + "a'")));
	}

	/** The last pattern has a number that is larger than a {@code long} can hold. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("patternsAboveALimitWithAWrongSyntax")
	void readGivesTheErrorOfTheLimitsWhenAPatternAboveALimitDoesNotHaveTheRe2Syntax(String form, String pattern) {
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
				ExpressionReader.read("'a' matches '" + pattern + "'"));
	}

	static Stream<Arguments> patternsAboveALimitWithAWrongSyntax() {
		return Stream.of(arguments("1,001 characters", "a".repeat(1_000) + "["),
				arguments("a size above 1,000,000", "(a{1000}){1000}["),
				arguments("a repetition with 20 digits", "a{99999999999999999999}"));
	}

	/**
	 * The first 2 patterns have a size of 49,000 and that of the column. With the pattern of the row, the expression has
	 * a size of exactly 50,000 and then 50,001. The first 2 patterns are inside the limit, so the third one is the first
	 * pattern above it.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			(a{2}){3}      ; b{988} ; b{989}
			(?P<n>a{2}){3} ; b{988} ; b{989}
			(a{2}b){3}     ; b{985} ; b{986}
			a{2,5}         ; b{992} ; b{993}
			a{2,}          ; b{997} ; b{998}
			a{0,}b         ; b{997} ; b{998}
			a*b+c?         ; b{994} ; b{995}
			a|b            ; b{997} ; b{998}
			[a-c]{2}       ; b{998} ; b{999}
			\\\\d{2}       ; b{998} ; b{999}
			\\\\pL{2}      ; b{948} ; b{949}
			""")
	void readGivesTheErrorOfTheLimitsAtTheFirstPatternAboveTheLimitWhenThePatternsHaveASizeAbove50000(
			String pattern, String upToTheLimit, String oneMore) {
		String text = "'a' matches '(a{48}){980}' && 'a' matches 'FILL' && 'a' matches 'PATTERN'"
			.replace("PATTERN", pattern);

		assertInstanceOf(Correct.class, ExpressionReader.read(text.replace("FILL", upToTheLimit)));
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 66),
				ExpressionReader.read(text.replace("FILL", oneMore)));
	}

	/** The size of the last 2 patterns is not in the range of an {@code int} and of a {@code long}. */
	@Test
	void readGivesTheErrorOfTheLimitsAtTheStartOfThePatternWhen1PatternHasASizeAbove50000() {
		Incorrect error = new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12);

		assertInstanceOf(Correct.class, ExpressionReader.read(FULL_SIZE));
		assertAll(() -> assertEquals(error, ExpressionReader.read("'a' matches '(a{48}){1000}b'")),
				() -> assertEquals(error, ExpressionReader.read("'a' matches '(" + "a".repeat(990) + "){333}'")),
				() -> assertEquals(error, ExpressionReader.read("'a' matches '(a{1000}){1000}'")),
				() -> assertEquals(error, ExpressionReader.read("'a' matches '((a{1000}){0,}){400}'")),
				() -> assertEquals(error, ExpressionReader.read("'a' matches '((a{1000})*){400}'")),
				() -> assertEquals(error, ExpressionReader
					.read("'a' matches 'a" + "(?){0,}(?){0,1}".repeat(64) + "(?){50}(?){50}'")),
				() -> assertEquals(error,
						ExpressionReader.read("'a' matches '(?i)[" + "b-\uFFFF".repeat(100) + "]'")),
				() -> assertEquals(error, ExpressionReader.read("'a' matches '([[:alpha:])]{1000}){400}'")),
				() -> assertEquals(error,
						ExpressionReader.read("'a' matches '(((a{1000}){1000}){1000}){1000}'")),
				() -> assertEquals(error,
						ExpressionReader.read("'a' matches '" + "(".repeat(64) + "a" + "){2}".repeat(64) + "'")));
	}

	/** The library repeats 1 part 1,000 times or less. The larger number has a size inside the limit. */
	@Test
	void readGivesTheErrorOfThePatternsWhenTheNumberOf1RepetitionIsAbove1000() {
		assertAll(() -> assertEquals(A, matchesOf("'a' matches 'a{1000}'").value()),
				() -> assertEquals(new Incorrect(ExpressionError.PATTERN, 12),
						ExpressionReader.read("'a' matches 'a{1001}'")));
	}

	/** The 11 expressions before the last one have 10,000 characters in their patterns, the last 2 of them 500 each. */
	@Test
	void readGivesTheErrorOfTheLimitsWhenThePatternsOfSeveralExpressionsHaveMoreThan10000CharactersTogether() {
		PatternBudget budget = new PatternBudget();
		for (int expression = 0; expression < 9; expression++) {
			assertInstanceOf(Correct.class,
					ExpressionReader.read("'a' matches '" + "\\\\d".repeat(500) + "'", budget));
		}
		assertInstanceOf(Correct.class, ExpressionReader.read("'a' matches '" + "a".repeat(500) + "'", budget));
		assertInstanceOf(Correct.class, ExpressionReader.read("'a' matches '" + "a".repeat(500) + "'", budget));
		assertFalse(budget.isExceeded(), "10,000 characters are above the limit");

		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
				ExpressionReader.read("'a' matches 'b'", budget));
		assertTrue(budget.isExceeded(), "10,001 characters are inside the limit");
	}

	/** The first pattern of the last expression fills the limit, so the second one is above it. */
	@Test
	void readGivesTheStartOfThePatternAboveTheLimitWhenTheSameExpressionHasAPatternInsideTheLimit() {
		PatternBudget characters = new PatternBudget();
		for (int expression = 0; expression < 9; expression++) {
			ExpressionReader.read("'a' matches '" + "a".repeat(1_000) + "'", characters);
		}
		PatternBudget size = new PatternBudget();
		ExpressionReader.read("'a' matches '(a{48}){990}'", size);

		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 1_030), ExpressionReader
			.read("'a' matches '" + "a".repeat(1_000) + "' && 'a' matches 'b'", characters));
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 36),
				ExpressionReader.read("'a' matches 'a{500}' && 'a' matches 'b'", size));
	}

	@Test
	void readGivesTheErrorOfTheLimitsWhenThePatternsOf2ExpressionsHaveASizeAbove50000Together() {
		PatternBudget budget = new PatternBudget();

		assertInstanceOf(Correct.class, ExpressionReader.read("'a' matches '(a{48}){999}'", budget));
		assertInstanceOf(Correct.class, ExpressionReader.read("'a' matches 'b{50}'", budget));
		assertFalse(budget.isExceeded(), "a size of 50,000 is above the limit");
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
				ExpressionReader.read("'a' matches 'b'", budget));
		assertTrue(budget.isExceeded(), "a size of 50,001 is inside the limit");
	}

	@Test
	void readStartsFromZeroWhenAnotherCounterIsAboveTheLimit() {
		PatternBudget above = new PatternBudget();
		PatternBudget other = new PatternBudget();

		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
				ExpressionReader.read("'a' matches '(a{1000}){1000}'", above));
		assertTrue(above.isExceeded(), "a size above 1,000,000 is inside the limit");
		assertInstanceOf(Correct.class, ExpressionReader.read(FULL_SIZE, other));
		assertFalse(other.isExceeded(), "the 2 counters are not separate");
	}

	/** The patterns have a size of 50,000 before the error, or in the incorrect pattern itself. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			'a' matches '(a{48}){1000}' && 1 = 2                | SYNTAX   | 33
			'a' matches '(a{48}){1000}' && (true                | SYNTAX   | 36
			'a' matches '(a{48}){1000}' && now()                | FUNCTION | 31
			'a' matches '(a{48}){999}b{49}' && 'a' matches '['  | PATTERN  | 47
			'a' matches '(a{48}){999}b{49}['                    | PATTERN  | 12
			""")
	void readCountsThePatternsOfAnExpressionWhenItIsIncorrect(String text, ExpressionError error, int position) {
		PatternBudget budget = new PatternBudget();

		assertEquals(new Incorrect(error, position), ExpressionReader.read(text, budget));
		assertFalse(budget.isExceeded(), "a size of 50,000 is above the limit");
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
				ExpressionReader.read("'a' matches 'b'", budget));
		assertTrue(budget.isExceeded(), "a size of 50,001 is inside the limit");
	}

	@Test
	void readDoesNotExceedTheCounterWhenOnly1PatternIsTooLong() {
		PatternBudget budget = new PatternBudget();

		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12),
				ExpressionReader.read("'a' matches '" + "a".repeat(1_001) + "'", budget));
		assertFalse(budget.isExceeded(), "1 pattern is above the limits of all patterns");
		assertInstanceOf(Correct.class, ExpressionReader.read("'a' matches 'b'", budget));
	}

	/** 500 groups in each other fill the 1,000 characters of a pattern. They must not fill the stack of the thread. */
	@Test
	void readGivesTheOperatorWhenAPatternHas500GroupsInEachOther() {
		assertEquals(A, matchesOf("'a' matches '" + "(".repeat(500) + ")".repeat(500) + "'").value());
	}

	/**
	 * The library prepares the pattern as 1,000 parts in each other, with recursion. It needs more than 300 KB of the
	 * stack for it, also when the JVM has compiled the library, and up to 768 KB before that. On a thread with a smaller
	 * stack, the expression is incorrect, and the reader does not end with an error of the JVM.
	 */
	@Test
	void readGivesTheErrorOfTheLimitsWhenTheStackOfTheThreadIsTooSmallForThePattern() throws InterruptedException {
		String text = "'a' matches 'a{0,1000}'";

		assertInstanceOf(Correct.class, readOnAThreadWithAStackOf(8 * 1024 * 1024, text));
		assertEquals(new Incorrect(ExpressionError.OUTSIDE_LIMITS, 12), readOnAThreadWithAStackOf(192 * 1024, text));
	}

	/** The expression has 2 backslashes for the 1 of the first pattern, and 1 for the quote of the second pattern. */
	@Test
	void containsLooksAtTheTextOfThePatternWhenThePatternHasEscapes() {
		PreparedPattern reference = matchesOf("'a' matches '\\\\{#global.a}'").pattern();
		PreparedPattern quote = matchesOf("'a' matches 'it\\'s {'").pattern();

		assertAll(() -> assertTrue(reference.contains("{#"), "the pattern does not have the start of a reference"),
				() -> assertTrue(quote.contains("it's"), "the pattern does not have the quote"),
				() -> assertFalse(quote.contains("\\"), "the pattern still has the backslash of the escape"),
				() -> assertFalse(quote.contains("{#"), "the pattern has the start of a reference"));
	}

	/** The library shows the pattern in its own text form and in the message of its exception. */
	@Test
	void readShowsNoPartOfThePatternInTheTextFormOfTheResult() {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		ExpressionResult correct = ExpressionReader.read("'a' matches '" + marker + "'");
		ExpressionResult incorrect = ExpressionReader.read("'a' matches '[" + marker + "'");

		assertInstanceOf(Correct.class, correct);
		assertFalse(correct.toString().contains(marker), "the text form of the tree has the marker");
		assertEquals(new Incorrect(ExpressionError.PATTERN, 12), incorrect);
		assertFalse(incorrect.toString().contains(marker), "the text form of the error has the marker");
	}

	private static final class EndedTextException extends RuntimeException {

		private static final long serialVersionUID = 1L;

	}

	/**
	 * A text with only the letter {@code a}.
	 *
	 * @param length the number of its characters
	 * @param end    the index of the first character that nobody can read
	 * @param ended  the exception for a read of this character or of one after it
	 */
	private record TextWithAnEnd(int length, int end, EndedTextException ended) implements CharSequence {

		@Override
		public char charAt(int index) {
			if (index >= end) {
				throw ended;
			}
			return 'a';
		}

		@Override
		public CharSequence subSequence(int from, int to) {
			throw ended;
		}

		@Override
		public String toString() {
			throw ended;
		}

	}

	/** @return the result; {@code null} when the read ends with an exception or an error */
	private static ExpressionResult readOnAThreadWithAStackOf(long bytes, String text) throws InterruptedException {
		AtomicReference<ExpressionResult> result = new AtomicReference<>();
		Thread thread = new Thread(null, () -> result.set(ExpressionReader.read(text)), "small-stack", bytes);
		thread.start();
		thread.join();
		return result.get();
	}

	private static Matches matchesOf(String text) {
		return assertInstanceOf(Matches.class, treeOf(text));
	}

	private static Expression treeOf(String text) {
		return assertInstanceOf(Correct.class, ExpressionReader.read(text)).tree();
	}

}
