package io.opencelium.core.invoker.legacy;

import java.util.Set;
import java.util.function.UnaryOperator;

final class BraceEscape {

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final String ESCAPED_OPEN = "\\{";

	private BraceEscape() {
	}

	static String escaped(String text, Set<String> itemNames) {
		return escaped(text, itemNames, UnaryOperator.identity());
	}

	/**
	 * Finds the placeholders in the old text only: the text that {@code plain} gives, for example a decoded value,
	 * could look like a new one.
	 */
	static String escaped(String text, Set<String> itemNames, UnaryOperator<String> plain) {
		StringBuilder escaped = new StringBuilder(text.length());
		int plainStart = 0;
		int i = 0;
		while (i < text.length()) {
			int close = text.charAt(i) == OPEN ? closingBrace(text, i) : -1;
			if (close > i + 1 && itemNames.contains(text.substring(i + 1, close))) {
				if (!appendPlain(escaped, text.substring(plainStart, i), plain)) {
					return null;
				}
				escaped.append(text, i, close + 1);
				i = close + 1;
				plainStart = i;
			}
			else {
				i++;
			}
		}
		return appendPlain(escaped, text.substring(plainStart), plain) ? escaped.toString() : null;
	}

	static int closingBrace(String text, int open) {
		for (int i = open + 1; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character == CLOSE) {
				return i;
			}
			if (character == OPEN) {
				return -1;
			}
		}
		return -1;
	}

	private static boolean appendPlain(StringBuilder escaped, String part, UnaryOperator<String> plain) {
		String text = plain.apply(part);
		if (text == null) {
			return false;
		}
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character == OPEN) {
				escaped.append(ESCAPED_OPEN);
			}
			else {
				escaped.append(character);
			}
		}
		return true;
	}

}
