package io.opencelium.execution.ocel;

import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;

public final class PreparedPattern {

	public static final int MAX_CHARACTERS = 1_000;

	/** 24 bytes in 2 queues, 48 for the object of a place with its match, and up to 8 in a list of free objects. */
	private static final long BYTES_OF_AN_INSTRUCTION = 80;

	private static final long BYTES_OF_A_GROUP = 8;

	/** Of RE2 and not of Java: an OpenCelium user writes it, and RE2 needs linear time for each pattern. */
	private final Pattern pattern;

	private PreparedPattern(Pattern pattern) {
		this.pattern = pattern;
	}

	static PreparedPattern of(String text, int start, PatternBudget budget) {
		// Before the library, because the read of an expensive pattern needs much time.
		budget.add(text);
		if (text.length() > MAX_CHARACTERS || budget.isExceeded()) {
			throw new IncorrectExpressionException(ExpressionError.OUTSIDE_LIMITS, start);
		}
		try {
			return new PreparedPattern(Pattern.compile(text));
		}
		catch (PatternSyntaxException refused) {
			// The exception holds the text of the pattern, so it must not be a cause.
			throw new IncorrectExpressionException(ExpressionError.PATTERN, start);
		}
		catch (StackOverflowError tooDeep) {
			// The library reads a{0,1000} with a recursion of 1,000 levels. With many groups, this needs almost 1 MB of
			// the stack, which is the full stack of a thread on some systems.
			throw new IncorrectExpressionException(ExpressionError.OUTSIDE_LIMITS, start);
		}
	}

	/** The caller must count it first: a short pattern can need more than 100 MB for 1 comparison. */
	long bytesOfAComparison() {
		return pattern.programSize() * (BYTES_OF_AN_INSTRUCTION + BYTES_OF_A_GROUP * pattern.groupCount());
	}

	boolean isFullMatch(CharSequence text) {
		try {
			return pattern.matcher(text).matches();
		}
		finally {
			// Otherwise, the pattern keeps the memory of each comparison until the end of the run. This is safe while
			// other threads compare: it frees only memory that no comparison uses.
			pattern.reset();
		}
	}

	public boolean contains(String characters) {
		return pattern.pattern().contains(characters);
	}

	/** Without the pattern: an expression can hold a credential. */
	@Override
	public String toString() {
		return "PreparedPattern[]";
	}

}
