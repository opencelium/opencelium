package io.opencelium.execution.ocel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.re2j.Pattern;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The counter must find each repetition that the RE2 library writes out, because a count that is too low lets an
 * expensive pattern pass the limit. These patterns are correct for the library, and a counter that reads them in a
 * simpler way than the library gives a count that is too low.
 */
class PatternRepetitionsTest {

	/** A change of the flags and an empty quoted text are no part, so the next repetition is around the one before it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a{20}(?i){30}", "a{20}(?){30}", "a{20}(?-s){30}", "a{20}\\Q\\E{30}",
			"a{20}(?i)\\Q\\E(?s){30}", "a{20}?(?i){30}", "(?:a{20})(?i){30}" })
	void inMultipliesTheRepetitionsWhenNoPartIsBetweenThem(String pattern) {
		assertEquals(600, countOfACorrect(pattern));
	}

	/**
	 * In each class, a bracket at the end of a range is a character, so the bracket after the colon ends the class and
	 * does not end a named class.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[!-[:]{30}", "[\\d--[:]{30}", "[\\pL--[:]{30}", "[\\p{L}--[:]{30}", "[!-\\x21--[:]{30}",
			"[!-\\x{21}--[:]{30}", "[!-\\041--[:]{30}", "[!-\uD83D\uDE00--[:]{30}", "[!-\\\uD83D\uDE00--[:]{30}" })
	void inCountsTheRepetitionOfAClassWhenARangeEndsWithAnOpeningBracket(String pattern) {
		assertEquals(30, countOfACorrect(pattern));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			[[:alpha:]{9}]{30}       ; 30
			[^]{9}]{30}              ; 30
			[]-a{9}]{30}             ; 30
			\\p{Greek}{30}           ; 30
			\\101{30}                ; 30
			\\Qa{9}\\E{30}           ; 30
			(?i:a{2}){30}            ; 60
			(?<name>a{2}){30}        ; 60
			a{2}|(b{3}|c){4}         ; 14
			(a{0}b){30}              ; 30
			""")
	void inCountsOnlyTheRepetitionsOfTheRe2SyntaxWhenOtherBracesAreInThePattern(String pattern, long repetitions) {
		assertEquals(repetitions, countOfACorrect(pattern));
	}

	/** Each group multiplies by 1,000, so the exact count is not in the range of a {@code long}. */
	@Test
	void inGivesTheLargestCountWhenTheNumberOfRepetitionsIsLarger() {
		assertEquals(1_000_000, PatternRepetitions.in("(".repeat(100) + "a" + "){1000}".repeat(100)));
	}

	/** A pattern that the library refuses shows nothing about the count, so the library must accept each of them. */
	private static long countOfACorrect(String pattern) {
		assertDoesNotThrow(() -> Pattern.compile(pattern));
		return PatternRepetitions.in(pattern);
	}

}
