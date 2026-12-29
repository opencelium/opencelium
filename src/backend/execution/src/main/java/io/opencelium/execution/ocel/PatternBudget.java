package io.opencelium.execution.ocel;

/** A save needs 1 budget for all its patterns: the library could need minutes for the patterns of a few MB. */
public final class PatternBudget {

	public static final int MAX_SIZE = 50_000;

	public static final int MAX_CHARACTERS = 10_000;

	private long size;

	private long characters;

	public boolean isExceeded() {
		return size > MAX_SIZE || characters > MAX_CHARACTERS;
	}

	void add(String pattern) {
		size += PatternSize.of(pattern);
		characters += pattern.length();
	}

}
