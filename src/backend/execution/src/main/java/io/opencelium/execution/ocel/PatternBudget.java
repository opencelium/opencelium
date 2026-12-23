package io.opencelium.execution.ocel;

/**
 * The counter of the patterns of several expressions, for example of all expressions of a workflow. The reader adds the
 * size and the characters of each pattern to it, also of a pattern in an incorrect expression.
 * <p>
 * The library for the patterns writes out each repetition, and it can go through each character of a range. So the
 * patterns of a workflow of a few MB can need minutes, and 1 pattern of 1,000 characters more than 20 MB of memory.
 * The counter gets each pattern before the library reads it, and the library reads no pattern above a limit.
 */
public final class PatternBudget {

	/**
	 * The largest size of all patterns together. The size is the number of parts after each repetition is written out,
	 * for example 10 for {@code (abc){2}}: 3 characters, and the start and the end of the group, 2 times.
	 */
	public static final int MAX_SIZE = 50_000;

	/** The largest number of characters of all patterns together. A character is 1 UTF-16 unit. */
	public static final int MAX_CHARACTERS = 10_000;

	private long size;

	private long characters;

	/** @return {@code true} when the patterns are above one of their limits together */
	public boolean isExceeded() {
		return size > MAX_SIZE || characters > MAX_CHARACTERS;
	}

	/** @param pattern the text of a pattern, also a text that is not correct */
	void add(String pattern) {
		size += PatternSize.of(pattern);
		characters += pattern.length();
	}

}
