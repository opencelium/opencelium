package io.opencelium.core.invoker.legacy;

import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * The escape of the opening brace in a text of an old invoker file. The text of an invoker has the placeholder of an
 * item, a name between braces that an item of the file has, and an opening brace that starts no placeholder is a
 * character of the text, so the converted text has it as <code>\{</code>. The URL, the header values and the default
 * values of the fields use the same rule.
 */
final class BraceEscape {

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final String ESCAPED_OPEN = "\\{";

	private BraceEscape() {
	}

	/**
	 * @param text      a text of the old file
	 * @param itemNames the names of the items of the old file
	 * @return the text with each placeholder of an item as it is and each other <code>{</code> as <code>\{</code>
	 */
	static String escaped(String text, Set<String> itemNames) {
		return escaped(text, itemNames, UnaryOperator.identity());
	}

	/**
	 * @param text      a text of the old file
	 * @param itemNames the names of the items of the old file
	 * @param plain     changes each part of the text that stands between the placeholders, for example it decodes it; a
	 *                  placeholder is read in the old text and never in the changed one. A {@code null} result means that
	 *                  the part cannot be changed.
	 * @return the text with each placeholder of an item as it is and each other <code>{</code>, also one that
	 *         {@code plain} gives, as <code>\{</code>; {@code null} when {@code plain} gives {@code null} for a part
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

	/**
	 * @return the index of the closing brace of the placeholder that opens at the index; -1 when the text has no closing
	 *         brace after it, or has an opening brace before the closing brace
	 */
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

	/** @return {@code false} when {@code plain} gives no text for the part; else the changed part is in the builder */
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
