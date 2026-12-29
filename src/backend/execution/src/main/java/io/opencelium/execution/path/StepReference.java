package io.opencelium.execution.path;

import java.util.Objects;

/** A text comes from an uploaded file and can be megabytes long, so each method reads it once, without recursion. */
public record StepReference(String stepId, InvokerPath path) {

	private static final char OPEN = '{';

	private static final char CLOSE = '}';

	private static final char ESCAPE = '\\';

	private static final char COLON = ':';

	private static final char RESERVED_START = '#';

	private static final char SEPARATOR = '.';

	private static final char OPEN_BRACKET = '[';

	private static final char CLOSE_BRACKET = ']';

	private static final char SINGLE_QUOTE = '\'';

	private static final char DOUBLE_QUOTE = '"';

	private static final int AFTER_START = 2;

	public StepReference {
		Objects.requireNonNull(stepId, "stepId");
		Objects.requireNonNull(path, "path");
	}

	public static Reading read(String text) {
		Objects.requireNonNull(text, "text");
		int start = startOfFirstReference(text);
		if (start < 0) {
			return new Incorrect();
		}
		if (start > 0) {
			return new ExtraText();
		}
		int close = closingBrace(text);
		if (close < 0) {
			return new Incorrect();
		}
		if (close < text.length() - 1) {
			return new ExtraText();
		}
		return reference(text.substring(AFTER_START, close));
	}

	/** Must read an escape as {@code PlaceholderText} does, so a backslash also goes past a colon. */
	private static int startOfFirstReference(String text) {
		int length = text.length();
		int i = 0;
		while (i < length) {
			char character = text.charAt(i);
			if (character == ESCAPE && i + 1 < length && isEscapable(text.charAt(i + 1))) {
				i += 2;
			}
			else if (character == OPEN && i + 1 < length && text.charAt(i + 1) == RESERVED_START) {
				return i;
			}
			else {
				i++;
			}
		}
		return -1;
	}

	/** As Jayway, reads a quote outside a bracket as a character of the name, for example {@code body.$.it's}. */
	private static int closingBrace(String text) {
		int length = text.length();
		int depth = 1;
		boolean inPath = false;
		int bracketDepth = 0;
		char quote = 0;
		int i = AFTER_START;
		while (i < length) {
			char character = text.charAt(i);
			if (quote != 0) {
				if (character == ESCAPE) {
					i++;
				}
				else if (character == quote) {
					quote = 0;
				}
			}
			else if (character == OPEN) {
				depth++;
			}
			else if (character == CLOSE) {
				depth--;
				if (depth == 0) {
					return i;
				}
			}
			else if (!inPath) {
				inPath = character == SEPARATOR;
			}
			else if (character == OPEN_BRACKET) {
				bracketDepth++;
			}
			else if (character == CLOSE_BRACKET) {
				if (bracketDepth > 0) {
					bracketDepth--;
				}
			}
			else if (bracketDepth > 0 && (character == SINGLE_QUOTE || character == DOUBLE_QUOTE)) {
				quote = character;
			}
			i++;
		}
		return -1;
	}

	private static Reading reference(String inside) {
		int separator = inside.indexOf(SEPARATOR);
		if (separator <= 0 || separator == inside.length() - 1) {
			return new Incorrect();
		}
		try {
			return new Found(new StepReference(inside.substring(0, separator),
					InvokerPath.parse(inside.substring(separator + 1))));
		}
		catch (IllegalArgumentException outsideTheDialect) {
			return new IncorrectPath();
		}
	}

	private static boolean isEscapable(char character) {
		return character == OPEN || character == COLON;
	}

	public sealed interface Reading permits Found, Incorrect, IncorrectPath, ExtraText {

	}

	public record Found(StepReference reference) implements Reading {

	}

	public record Incorrect() implements Reading {

	}

	public record IncorrectPath() implements Reading {

	}

	public record ExtraText() implements Reading {

	}

}
