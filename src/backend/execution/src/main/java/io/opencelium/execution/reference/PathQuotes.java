package io.opencelium.execution.reference;

/**
 * Tells which characters of a path are in a quoted text, for example the name in <code>$['a}b']</code>. The caller gives
 * the characters of the path from left to right. A quote opens a quoted text only inside a bracket: a quote in a name
 * in dot notation, for example <code>$.it's</code>, is a character of the name. The same quote closes the quoted text,
 * and a backslash in it goes past the next character, so an escaped quote closes nothing.
 */
final class PathQuotes {

	private static final char ESCAPE = '\\';

	/** The quote that closes the open quoted text; 0 outside a quoted text. */
	private char quote;

	private boolean escaped;

	private int openBrackets;

	/** @return {@code true} when the next character of the path is in a quoted text or is a quote of it */
	boolean next(char character) {
		if (quote != 0) {
			if (escaped) {
				escaped = false;
			}
			else if (character == ESCAPE) {
				escaped = true;
			}
			else if (character == quote) {
				quote = 0;
			}
			return true;
		}
		switch (character) {
			case '[' -> openBrackets++;
			case ']' -> openBrackets = Math.max(0, openBrackets - 1);
			case '\'', '"' -> quote = openBrackets > 0 ? character : 0;
			default -> {
			}
		}
		return quote != 0;
	}

}
