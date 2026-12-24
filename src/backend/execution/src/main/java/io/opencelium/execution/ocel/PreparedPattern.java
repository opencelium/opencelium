package io.opencelium.execution.ocel;

import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;

/**
 * A correct pattern in the form that a comparison uses, so that a later use reads no text again. It does not show the
 * pattern, because a text of a node can be a credential.
 * <p>
 * An OpenCelium user writes the pattern, so the RE2 library reads it: the time of its search is linear to the length of
 * the text, for each pattern.
 */
public final class PreparedPattern {

	/** The largest number of characters of a pattern. A character is 1 UTF-16 unit, as in a JavaScript text. */
	public static final int MAX_CHARACTERS = 1_000;

	/**
	 * The library writes a pattern as a list of instructions, and a search can be at each of them at the same time. For 1
	 * instruction, it uses 24 bytes in its 2 queues, 24 bytes for the object of the place, 24 bytes for the start and the end
	 * of the full match, and up to 8 bytes in its list of free objects. The numbers are for a JVM with a heap of less than 32
	 * GB, as those of {@link MemoryEstimate}.
	 */
	private static final long BYTES_OF_AN_INSTRUCTION = 80;

	/** Each object of a place also has the start and the end of each group, although a comparison does not use them. */
	private static final long BYTES_OF_A_GROUP = 8;

	private final Pattern pattern;

	private PreparedPattern(Pattern pattern) {
		this.pattern = pattern;
	}

	/**
	 * Prepares a pattern. The limits come before the library, because the read of an expensive pattern needs much time.
	 *
	 * @param text   the characters of the pattern without its quotes, with a quote and a backslash in place of their escapes
	 * @param start  the index of the pattern in its expression, for the error
	 * @param budget the counter of the patterns, which also gets a pattern that is not correct
	 * @throws IncorrectExpressionException when the pattern is above a limit, needs too much of the stack, or does not
	 *                                      have the RE2 syntax
	 */
	static PreparedPattern of(String text, int start, PatternBudget budget) {
		budget.add(text);
		if (text.length() > MAX_CHARACTERS || budget.isExceeded()) {
			throw new IncorrectExpressionException(ExpressionError.OUTSIDE_LIMITS, start);
		}
		try {
			return new PreparedPattern(Pattern.compile(text));
		}
		catch (PatternSyntaxException refused) {
			// The exception holds the text of the pattern, so it ends here and is not a cause.
			throw new IncorrectExpressionException(ExpressionError.PATTERN, start);
		}
		catch (StackOverflowError tooDeep) {
			// The library prepares a{0,1000} as 1,000 parts in each other, with recursion. Together with many groups, this
			// needs almost 1 MB of the stack, which is the full stack of a thread on some systems.
			throw new IncorrectExpressionException(ExpressionError.OUTSIDE_LIMITS, start);
		}
	}

	/**
	 * Estimates the memory of 1 comparison. A short pattern with many groups and a large repetition can need more than 100
	 * MB for each comparison, so the caller counts this memory before it starts one.
	 *
	 * @return the approximate bytes that the library uses when the comparison is at each place of the pattern, without the
	 *         text
	 */
	long bytesOfAComparison() {
		return pattern.programSize() * (BYTES_OF_AN_INSTRUCTION + BYTES_OF_A_GROUP * pattern.groupCount());
	}

	/**
	 * Compares a text with the pattern. Several threads can do this at the same time.
	 * <p>
	 * The library keeps the memory of a comparison in the pattern for the next one, and it keeps as many of them as there
	 * were comparisons at the same time. All rounds of a LOOP use 1 pattern until the end of the run, so each comparison
	 * frees this memory at its end. The other threads continue: the library takes the memory out of the pattern for the time
	 * of a comparison, so only memory that no comparison uses is there.
	 *
	 * @param text the text; when the read of a character throws an exception, the comparison ends with this exception
	 * @return {@code true} when the full text agrees with the pattern
	 * @throws StackOverflowError when the pattern has too many repetitions in sequence or in each other for the stack of the
	 *                            thread. A later comparison on a thread with a larger stack gives its result.
	 */
	boolean isFullMatch(CharSequence text) {
		try {
			return pattern.matcher(text).matches();
		}
		finally {
			pattern.reset();
		}
	}

	/**
	 * Looks at the text of the pattern and compares nothing with it.
	 *
	 * @param characters some characters in sequence
	 * @return {@code true} when the text of the pattern has them, after the change of its escapes
	 */
	public boolean contains(String characters) {
		return pattern.pattern().contains(characters);
	}

	/** Without the pattern, which the library shows in its text form. */
	@Override
	public String toString() {
		return "PreparedPattern[]";
	}

}
