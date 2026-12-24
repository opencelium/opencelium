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

	/** @return {@code true} when the full text agrees with the pattern */
	public boolean isFullMatch(String text) {
		return pattern.matches(text);
	}

	/**
	 * Compares a text that is not a {@link String}, for example one that counts the reads of its characters.
	 *
	 * @param text the text; when the read of a character throws an exception, the comparison ends with this exception
	 * @return {@code true} when the full text agrees with the pattern
	 */
	boolean isFullMatch(CharSequence text) {
		throw new UnsupportedOperationException();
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
