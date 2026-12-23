package io.opencelium.execution.ocel;

/** The size of 1 pattern after each repetition is written out, without the library that later reads the pattern. */
final class PatternSize {

	private PatternSize() {
	}

	/**
	 * @param pattern the text of a pattern, also a text that is not correct
	 * @return the number of parts, and 1,000,000 for each larger number
	 */
	static long of(String pattern) {
		throw new UnsupportedOperationException();
	}

}
