package io.opencelium.common.text;

import java.util.OptionalInt;

/**
 * An ISO control character, or a bidi embedding, override or isolate, in a text from outside could forge a line, move
 * the cursor or clear the screen. A line feed is one too: split a text of several lines first.
 */
public final class TerminalText {

	private static final char REPLACEMENT = '?';

	private static final char FIRST_BIDI_EMBEDDING = '\u202A';

	private static final char LAST_BIDI_EMBEDDING = '\u202E';

	private static final char FIRST_BIDI_ISOLATE = '\u2066';

	private static final char LAST_BIDI_ISOLATE = '\u2069';

	private TerminalText() {
	}

	public static String printable(String text) {
		char[] chars = text.toCharArray();
		for (int i = 0; i < chars.length; i++) {
			if (isControl(chars[i])) {
				chars[i] = REPLACEMENT;
			}
		}
		return new String(chars);
	}

	public static OptionalInt firstControl(String text) {
		return text.chars().filter(c -> isControl((char) c)).findFirst();
	}

	private static boolean isControl(char c) {
		return Character.isISOControl(c) || c >= FIRST_BIDI_EMBEDDING && c <= LAST_BIDI_EMBEDDING
				|| c >= FIRST_BIDI_ISOLATE && c <= LAST_BIDI_ISOLATE;
	}

}
