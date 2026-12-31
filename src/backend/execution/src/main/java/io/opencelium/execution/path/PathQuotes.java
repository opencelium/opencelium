package io.opencelium.execution.path;

/** As Jayway, reads a quote outside a bracket as a character of the name, for example {@code $.it's}. */
public final class PathQuotes {

	private static final char ESCAPE = '\\';

	private char quote;

	private boolean escaped;

	private int openBrackets;

	public boolean next(char character) {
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
