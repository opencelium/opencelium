package io.opencelium.execution.ocel;

import io.opencelium.execution.path.RunJson;

/**
 * Makes 1 text from its parts, in the limits of 1 calculation. The {@link CalculationMeter} counts the memory and the
 * characters of each part before the text keeps it. So the calculation ends before a text above the memory limit exists,
 * and at the time limit also during the copy of a large part.
 */
final class CountedText {

	/** The copy of this many characters needs some microseconds. */
	private static final int CHARACTERS_OF_A_COPY = 8_192;

	private final StringBuilder text = new StringBuilder();

	private final int position;

	private final CalculationMeter meter;

	/** @param position the start of the part of the expression that makes the text, for an error */
	CountedText(int position, CalculationMeter meter) {
		this.position = position;
		this.meter = meter;
		meter.addBytes(MemoryEstimate.ofText(0), position);
	}

	void append(String characters) {
		append(characters, 0, characters.length());
	}

	/** Adds the characters from the start to the end, without the one at the end. */
	void append(String characters, int start, int end) {
		int next = start;
		while (next < end) {
			int length = Math.min(end - next, CHARACTERS_OF_A_COPY);
			count(length);
			text.append(characters, next, next + length);
			next += length;
		}
	}

	/** @param length the number of characters, which is some thousand or less */
	void append(char[] characters, int offset, int length) {
		count(length);
		text.append(characters, offset, length);
	}

	/** @return the text with all parts */
	String complete() {
		return text.toString();
	}

	private void count(int characters) {
		meter.steps(characters, position);
		meter.addBytes(MemoryEstimate.ofCharacters(characters), position);
		if (text.length() > RunJson.MAX_CHARACTERS - characters) {
			throw FailedCalculationException.aboveMemory(position);
		}
	}

}
