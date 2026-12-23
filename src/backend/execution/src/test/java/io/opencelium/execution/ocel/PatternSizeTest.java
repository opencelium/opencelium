package io.opencelium.execution.ocel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.re2j.Pattern;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The size of a pattern is the number of its parts after the RE2 library wrote out each repetition. A character, a
 * character class and each of the signs {@code | * + ?} is 1 part, and a group is 2 parts. Each Unicode class such as
 * {@code \pL} adds 50 parts 1 time, because its table of characters is large and all repetitions share it. Each range of
 * a character class adds 1 part for each 100 characters in it, also 1 time: after {@code (?i)}, the library goes through
 * each character of a range.
 * <p>
 * The count must find each repetition that the library writes out, because a count that is too low lets an expensive
 * pattern pass the limit. The library accepts each pattern here, and a count that reads some of them in a simpler way
 * than the library is too low.
 */
class PatternSizeTest {

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			srv-[0-9]+                                                     ; 6
			(abc){2}                                                       ; 10
			(a{2}){3}                                                      ; 12
			(?:a{2}){3}                                                    ; 12
			(?i:a{2}){3}                                                   ; 12
			(?i-s:a{2}){3}                                                 ; 12
			(?<name>a{2}){3}                                               ; 12
			(?P<name>a{2}){3}                                              ; 12
			(){3}                                                          ; 6
			a{2,5}                                                         ; 8
			a{2,}                                                          ; 3
			a*b+c?                                                         ; 6
			(a*){3}                                                        ; 12
			a{2}|(b{3}|c){4}                                               ; 31
			(a{0}b){30}                                                    ; 120
			\\Qabc\\E{3}                                                   ; 5
			[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,255}\\.[A-Za-z]{2,24}   ; 684
			""")
	void ofCountsEachPartAsOftenAsTheLibraryWritesItOutWhenAPatternHasRepetitions(String pattern, long size) {
		assertEquals(size, sizeOfACorrect(pattern));
	}

	/**
	 * Without a part between them, the library keeps each of these signs, and a repetition around them writes them out. So
	 * a short pattern can have many thousands of them.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			a{0,}                              ; 2
			a{1,}                              ; 2
			a{0,1}                             ; 2
			a{1,1}                             ; 1
			a{0,1000}                          ; 2000
			a{0,}(?){1,}(?){0,}(?){1,}         ; 5
			a{0,}(?i){0,1}\\Q\\E{50}           ; 150
			(a{0,}(?){1,}){50}                 ; 250
			""")
	void ofCountsTheSignsThatTheLibraryWritesWhenARepetitionHasNoEndOrALargerEnd(String pattern, long size) {
		assertEquals(size, sizeOfACorrect(pattern));
	}

	/** The table of a Unicode class adds 50, also in a character class, and a repetition does not change it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			\\pL               ; 51
			\\PL{30}           ; 80
			\\p{Greek}{30}     ; 80
			(\\pL\\p{N}){2}    ; 108
			[\\pL\\pN_]{30}    ; 130
			[^\\P{L}]{30}      ; 80
			\\\\pL             ; 3
			\\Q\\pL\\E         ; 3
			\\d\\w\\s          ; 3
			""")
	void ofAdds50OnlyOnceForEachUnicodeClassWhenAPatternHasUnicodeClasses(String pattern, long size) {
		assertEquals(size, sizeOfACorrect(pattern));
	}

	/** The ends of a range can be characters or escapes. A repetition of the class does not change what its ranges add. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			[\\x{100}-\\x{162}]                   ; 1
			[\\x{100}-\\x{163}]                   ; 2
			[^\\x{100}-\\x{163}]                  ; 2
			[\\x{100}-\\x{0000000000163}]         ; 2
			[\\x00-\\x7F]                         ; 2
			[\\000-\\377]                         ; 3
			[!-\uD83D\uDE00]                      ; 1285
			[\\!-\\\uD83D\uDE00]                  ; 1285
			[b-\\x{FFFF}B-\\x{FFFF}]              ; 1309
			[\\x{4E00}-\\x{9FFF}]{30}             ; 239
			[\\x{0}-\\x{10FFFF}]                  ; 11142
			(?i)[b-\\x{FFFF}]                     ; 655
			[\\n-~]                               ; 2
			[\\a-j]                               ; 2
			[\\t-l]                               ; 2
			[\\v-n]                               ; 2
			[\\f-o]                               ; 2
			[\\r-p]                               ; 2
			[\\x00-\\t]                           ; 1
			""")
	void ofAdds1ForEach100CharactersOfARangeWhenAClassHasALargeRange(String pattern, long size) {
		assertEquals(size, sizeOfACorrect(pattern));
	}

	/** The hyphen in the last 2 classes makes no range. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[A-Za-z0-9._%+-]", "[\u00C0-\u00FF]", "[\u0410-\u042F\u0430-\u044F\u0401\u0451]", "[ -~]",
			"[!\\-\uFFFF]", "[!\uFFFF-]" })
	void ofAddsNothingWhenAClassHasOnlyUsualRangesOrNoRange(String pattern) {
		assertEquals(1, sizeOfACorrect(pattern));
	}

	/** A change of the flags and an empty quoted text are no part, so the next repetition is around the one before it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			a{20}(?i){30}              ; 600
			a{20}(?){30}               ; 600
			a{20}(?-s){30}             ; 600
			a{20}\\Q\\E{30}            ; 600
			a{20}(?i)\\Q\\E(?s){30}    ; 600
			a{20}?(?i){30}             ; 630
			(?:a{20})(?i){30}          ; 660
			""")
	void ofMultipliesTheRepetitionsWhenNoPartIsBetweenThem(String pattern, long size) {
		assertEquals(size, sizeOfACorrect(pattern));
	}

	/**
	 * In each class, a bracket at the end of a range is a character, so the bracket after the colon ends the class and
	 * does not end a named class.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[!-[:]{30}", "[\\d--[:]{30}", "[!-\\x21--[:]{30}", "[!-\\x{21}--[:]{30}",
			"[!-\\041--[:]{30}" })
	void ofCountsTheRepetitionOfAClassWhenARangeEndsWithAnOpeningBracket(String pattern) {
		assertEquals(30, sizeOfACorrect(pattern));
	}

	/** The range from the exclamation mark to the emoji has 128,480 characters. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[!-\uD83D\uDE00--[:]{30}", "[!-\\\uD83D\uDE00--[:]{30}" })
	void ofCountsTheRepetitionOfAClassWhenARangeIsAfterALargeRange(String pattern) {
		assertEquals(1_314, sizeOfACorrect(pattern));
	}

	/** Each of these classes also has the table of a Unicode class. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[\\pL--[:]{30}", "[\\p{L}--[:]{30}" })
	void ofCountsTheRepetitionOfAClassWhenARangeIsAfterAUnicodeClass(String pattern) {
		assertEquals(80, sizeOfACorrect(pattern));
	}

	/** Each character of braces that are no repetition is a part, or it belongs to a character class or an escape. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			\\{2}                    ; 3
			[{2}]                    ; 1
			[]{2}]                   ; 1
			[\\]{2}]                 ; 1
			\\Q{2}\\E                ; 3
			\\Q{2}                   ; 3
			\\x{41}                  ; 1
			a{2                      ; 3
			a{,5}                    ; 5
			[[:alpha:]{9}]{30}       ; 30
			[^]{9}]{30}              ; 30
			[]-a{9}]{30}             ; 30
			\\Qa{9}\\E{30}           ; 33
			\\Q[!-\\x{FFFF}]\\E      ; 12
			""")
	void ofCountsBracesAsCharactersWhenTheyAreNoRepetition(String pattern, long size) {
		assertEquals(size, sizeOfACorrect(pattern));
	}

	/** The repeated character is a backslash, a brace, an opening bracket, or the character with the code 41. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\\\\{2}", "\\{{2}", "[{]{2}", "[[]{2}", "\\Q{\\E{2}", "\\x{41}{2}", "\\101{2}" })
	void ofCountsTheRepetitionWhenTheRepeatedPartIsAnEscapeOrACharacterClass(String pattern) {
		assertEquals(2, sizeOfACorrect(pattern));
	}

	/** The library keeps an empty part for it, and it writes out this empty part for a repetition around it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			a{0}                       ; 1
			(a{2}){0}                  ; 4
			(a{2}){0,0}                ; 4
			(a{0}b{0}){200}            ; 800
			a{0}(?i){200}(?i){200}     ; 40000
			""")
	void ofCountsAPart1TimeWhenItIsRepeated0Times(String pattern, long size) {
		assertEquals(size, sizeOfACorrect(pattern));
	}

	/** Each group multiplies by 1,000, so the exact size is not in the range of a {@code long}. */
	@Test
	void ofGivesTheLargestSizeWhenTheSizeIsLarger() {
		assertEquals(1_000_000, PatternSize.of("(".repeat(100) + "a" + "){1000}".repeat(100)));
	}

	/** A pattern that the library refuses shows nothing about the size, so the library must accept each of them. */
	private static long sizeOfACorrect(String pattern) {
		assertDoesNotThrow(() -> Pattern.compile(pattern));
		return PatternSize.of(pattern);
	}

}
