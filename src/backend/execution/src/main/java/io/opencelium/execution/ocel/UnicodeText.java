package io.opencelium.execution.ocel;

import java.util.Locale;

/**
 * Applies the rules of Unicode for letters and for white space to a text of a run. The language of the computer has no
 * effect on them.
 * <p>
 * For some letters, the time that {@link String} needs to change the case grows with the square of the length, and
 * nothing can stop it: 1 million letters {@code U+0130} need almost 1 minute. So this class changes a text in small
 * parts, and the {@link CalculationMeter} counts each part.
 */
final class UnicodeText {

	/** {@link String} needs less than a millisecond for this many characters, also for the letters with the most work. */
	private static final int CHARACTERS_OF_A_PART = 1_000;

	/** The 1 letter whose small form depends on the letters around it. */
	private static final char CAPITAL_SIGMA = '\u03A3';

	private static final String SMALL_SIGMA = "\u03C3";

	private static final String SMALL_SIGMA_AT_THE_END_OF_A_WORD = "\u03C2";

	/** The punctuation characters that Unicode permits in a word, for example the apostrophe. */
	private static final String PUNCTUATION_IN_A_WORD = "'.:\u00B7\u0387\u055F\u05F4\u2018\u2019\u2024\u2027\uFE13"
			+ "\uFE52\uFE55\uFF07\uFF0E\uFF1A";

	private UnicodeText() {
	}

	/**
	 * @param position the start of the function that changes the text, for an error
	 * @return the text in capital letters, in their full form: 1 letter can give up to 3 characters
	 */
	static String upper(String text, int position, CalculationMeter meter) {
		CountedText capitals = new CountedText(position, meter);
		int start = 0;
		while (start < text.length()) {
			int end = endOfThePart(text, start);
			capitals.append(text.substring(start, end).toUpperCase(Locale.ROOT));
			start = end;
		}
		return capitals.complete();
	}

	/**
	 * @param position the start of the function that changes the text, for an error
	 * @return the text in small letters, in their full form
	 */
	static String lower(String text, int position, CalculationMeter meter) {
		CountedText smallLetters = new CountedText(position, meter);
		int start = 0;
		while (start < text.length()) {
			int end = endOfThePart(text, start);
			int sigma = text.indexOf(CAPITAL_SIGMA, start, end);
			if (sigma == start) {
				smallLetters.append(isAtTheEndOfAWord(text, sigma, position, meter) ? SMALL_SIGMA_AT_THE_END_OF_A_WORD
						: SMALL_SIGMA);
				start++;
			}
			else {
				// Without a sigma, the small form of a part does not depend on the text around it.
				int endOfTheLetters = sigma < 0 ? end : sigma;
				smallLetters.append(text.substring(start, endOfTheLetters).toLowerCase(Locale.ROOT));
				start = endOfTheLetters;
			}
		}
		return smallLetters.complete();
	}

	/** @return {@code true} for each character with the property White_Space, also for a no-break space */
	static boolean isWhiteSpace(char character) {
		return Character.isSpaceChar(character) || character >= '\t' && character <= '\r' || character == '\u0085';
	}

	/** @return the end of the part from the start, which is not between the 2 halves of a character */
	private static int endOfThePart(String text, int start) {
		int end = Math.min(start + CHARACTERS_OF_A_PART, text.length());
		return end < text.length() && Character.isSurrogatePair(text.charAt(end - 1), text.charAt(end)) ? end + 1 : end;
	}

	/** @return {@code true} when a letter is before the sigma in its word, and no letter is after it */
	private static boolean isAtTheEndOfAWord(String text, int sigma, int position, CalculationMeter meter) {
		int before = sigma;
		while (before > 0 && isIgnoredInAWord(text.codePointBefore(before))) {
			meter.step(position);
			before -= Character.charCount(text.codePointBefore(before));
		}
		if (before == 0 || !hasCase(text.codePointBefore(before))) {
			return false;
		}
		int after = sigma + 1;
		while (after < text.length() && isIgnoredInAWord(text.codePointAt(after))) {
			meter.step(position);
			after += Character.charCount(text.codePointAt(after));
		}
		return after == text.length() || !hasCase(text.codePointAt(after));
	}

	private static boolean hasCase(int character) {
		return Character.isUpperCase(character) || Character.isLowerCase(character) || Character.isTitleCase(character);
	}

	/** @return {@code true} for a character that does not end a word, for example an accent */
	private static boolean isIgnoredInAWord(int character) {
		return switch (Character.getType(character)) {
			case Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT, Character.MODIFIER_LETTER,
					Character.MODIFIER_SYMBOL -> true;
			default -> PUNCTUATION_IN_A_WORD.indexOf(character) >= 0;
		};
	}

}
