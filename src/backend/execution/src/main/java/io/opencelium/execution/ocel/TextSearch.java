package io.opencelium.execution.ocel;

/**
 * 1 search in a text of a run. The 2 texts can have millions of characters, and an almost equal part can be at each place
 * of the text. The search of {@link String} can then need hours, and nothing can stop it. So this class compares the
 * characters itself, and each comparison is 1 step of the {@link CalculationMeter}, which ends the search at the time
 * limit.
 * <p>
 * An index counts UTF-16 units, as in a JavaScript text.
 */
final class TextSearch {

	/** In the part of {@link #isLike}, this character is each text or none. */
	private static final char STAR = '*';

	private final String text;

	private final String part;

	private final CalculationMeter meter;

	/** The start of the operator or of the function that searches, for an error. */
	private final int position;

	/**
	 * @param text     the text in which the operator or the function searches
	 * @param part     the text for which it searches
	 * @param meter    counts each comparison of 2 characters
	 * @param position the start of the operator or of the function, for an error
	 */
	TextSearch(String text, String part, CalculationMeter meter, int position) {
		this.text = text;
		this.part = part;
		this.meter = meter;
		this.position = position;
	}

	/** @return {@code true} when the part is at 1 place of the text or more; the empty part is in each text */
	boolean contains() {
		return placeFrom(0) >= 0;
	}

	/**
	 * @param firstPlace the index of the text at which the search starts
	 * @return the first index of the text with the part; -1 when it has none there or after it
	 */
	int placeFrom(int firstPlace) {
		return placeOf(0, part.length(), firstPlace, false);
	}

	boolean startsWith() {
		return isAt(0, 0, part.length(), false);
	}

	boolean endsWith() {
		return isAt(text.length() - part.length(), 0, part.length(), false);
	}

	/**
	 * Compares the full text with the part, in which {@code *} is each text or none. Capital and small letters are equal.
	 * <p>
	 * The characters between 2 stars take the first place after the characters before them. A later place leaves less of
	 * the text for the characters after them, so the search never goes back to an earlier star. Without this rule, a part
	 * with many stars needs billions of attempts.
	 */
	boolean isLike() {
		int star = starFrom(0);
		if (star == part.length()) {
			return text.length() == part.length() && isAt(0, 0, star, true);
		}
		if (!isAt(0, 0, star, true)) {
			return false;
		}
		int place = star;
		int start = star + 1;
		for (int end = starFrom(start); end < part.length(); end = starFrom(start)) {
			// 2 stars without a character between them compare nothing, and a part can have millions of them.
			meter.step(position);
			place = placeOf(start, end, place, true);
			if (place < 0) {
				return false;
			}
			place += end - start;
			start = end + 1;
		}
		int lastPlace = text.length() - (part.length() - start);
		return lastPlace >= place && isAt(lastPlace, start, part.length(), true);
	}

	/** @return the index of the first star of the part from the index; the length of the part when it has none there */
	private int starFrom(int index) {
		int star = index;
		while (star < part.length() && part.charAt(star) != STAR) {
			meter.step(position);
			star++;
		}
		return star;
	}

	/**
	 * Looks for the characters of the part from the start to the end.
	 *
	 * @param firstPlace the index of the text at which the search starts
	 * @return the first index of the text with these characters; -1 when it has none
	 */
	private int placeOf(int start, int end, int firstPlace, boolean ignoreCase) {
		int lastPlace = text.length() - (end - start);
		for (int place = firstPlace; place <= lastPlace; place++) {
			if (isAt(place, start, end, ignoreCase)) {
				return place;
			}
		}
		return -1;
	}

	/** @return {@code true} when the characters of the part from the start to the end are at the place of the text */
	private boolean isAt(int place, int start, int end, boolean ignoreCase) {
		if (place < 0 || place + end - start > text.length()) {
			return false;
		}
		for (int index = start; index < end; index++) {
			meter.step(position);
			int textIndex = place + index - start;
			if (text.charAt(textIndex) != part.charAt(index) && !(ignoreCase && isSameLetter(textIndex, index))) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Compares 2 letters as {@link String#equalsIgnoreCase} does, without the language of the computer. Some letters are
	 * equal only as capital letters, for example the 2 small forms of the Greek sigma, and some only as small letters.
	 */
	private boolean isSameLetter(int textIndex, int partIndex) {
		int letter = Character.toUpperCase(letterAt(text, textIndex));
		int other = Character.toUpperCase(letterAt(part, partIndex));
		return letter == other || Character.toLowerCase(letter) == Character.toLowerCase(other);
	}

	/**
	 * Some letters have 2 characters, and their capital and small forms differ only in the second one. So the index of the
	 * second character gives the full letter.
	 */
	private static int letterAt(String characters, int index) {
		return Character.codePointBefore(characters, index + 1);
	}

}
