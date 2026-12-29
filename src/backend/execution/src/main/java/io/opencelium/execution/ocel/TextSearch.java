package io.opencelium.execution.ocel;

/** The search of {@link String} can need hours for millions of characters, and nothing can stop it. */
final class TextSearch {

	private static final char STAR = '*';

	private final String text;

	private final String part;

	private final CalculationMeter meter;

	private final int position;

	TextSearch(String text, String part, CalculationMeter meter, int position) {
		this.text = text;
		this.part = part;
		this.meter = meter;
		this.position = position;
	}

	boolean contains() {
		return placeFrom(0) >= 0;
	}

	int placeFrom(int firstPlace) {
		return placeOf(0, part.length(), firstPlace, false);
	}

	boolean startsWith() {
		return isAt(0, 0, part.length(), false);
	}

	boolean endsWith() {
		return isAt(text.length() - part.length(), 0, part.length(), false);
	}

	/** The first place for the characters between 2 stars is sufficient, so the search never goes back to a star. */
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

	private int starFrom(int index) {
		int star = index;
		while (star < part.length() && part.charAt(star) != STAR) {
			meter.step(position);
			star++;
		}
		return star;
	}

	private int placeOf(int start, int end, int firstPlace, boolean ignoreCase) {
		int lastPlace = text.length() - (end - start);
		for (int place = firstPlace; place <= lastPlace; place++) {
			if (isAt(place, start, end, ignoreCase)) {
				return place;
			}
		}
		return -1;
	}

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

	/** Some letters are equal only as capital letters, for example the 2 small sigmas, and some only as small ones. */
	private boolean isSameLetter(int textIndex, int partIndex) {
		int letter = Character.toUpperCase(letterAt(text, textIndex));
		int other = Character.toUpperCase(letterAt(part, partIndex));
		return letter == other || Character.toLowerCase(letter) == Character.toLowerCase(other);
	}

	/** Of a letter with 2 characters, only the second one differs in the 2 forms, and its index gives the letter. */
	private static int letterAt(String characters, int index) {
		return Character.codePointBefore(characters, index + 1);
	}

}
