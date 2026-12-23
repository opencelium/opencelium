package io.opencelium.execution.ocel;

/**
 * The counter of the patterns of several expressions, for example of all expressions of a workflow. The reader adds the
 * repetitions and the characters of each pattern to it, also of a pattern in an incorrect expression.
 */
public final class PatternBudget {

	/** A counter without a pattern. */
	public PatternBudget() {
		throw new UnsupportedOperationException();
	}

	/** @return {@code true} when the patterns are above one of their limits together */
	public boolean isExceeded() {
		throw new UnsupportedOperationException();
	}

}
