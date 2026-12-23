package io.opencelium.execution.ocel;

/**
 * The counter of the patterns of several expressions, for example of all expressions of a workflow. The reader adds the
 * repetitions and the characters of each pattern to it, also of a pattern in an incorrect expression.
 * <p>
 * The library for the patterns writes out each repetition, and it can go through each character of a range. So the
 * patterns of a workflow of a few MB can need minutes, and 10,000 repetitions of a long group 300 MB of memory. The
 * counter gets each pattern before the library reads it, and the library reads no pattern above a limit.
 */
public final class PatternBudget {

	/** The largest number of repetitions in all patterns together, for example 6 for {@code (a{2}){3}}. */
	public static final int MAX_REPETITIONS = 1_000;

	/** The largest number of characters of all patterns together. A character is 1 UTF-16 unit. */
	public static final int MAX_CHARACTERS = 10_000;

	private long repetitions;

	private long characters;

	/** @return {@code true} when the patterns are above one of their limits together */
	public boolean isExceeded() {
		return repetitions > MAX_REPETITIONS || characters > MAX_CHARACTERS;
	}

	/** @param pattern the text of a pattern, also a text that is not correct */
	void add(String pattern) {
		repetitions += PatternRepetitions.in(pattern);
		characters += pattern.length();
	}

}
