package io.opencelium.execution.path;

import java.util.Objects;

/**
 * A step reference {@code {#stepId.path}} in the text of a private item: it names an authentication step and a path
 * in the response of that step, for example {@code {#login.body.$.access_token}}. The step ID is the text between
 * <code>{#</code> and the first dot, and the path is the text after that dot, up to the closing brace. The reference
 * ends at the brace that closes its opening brace: the reader counts the braces outside a quoted text of the path, so
 * a brace in a quoted name, for example <code>body.$['a}b']</code>, or in a quoted value of a filter does not end it,
 * and a quote that a backslash escapes does not end a quoted text. A quote opens a quoted text only inside a bracket
 * of the path: a quote in a name in dot notation, for example <code>body.$.it's</code>, is a character of the name, as
 * the reader of Jayway JsonPath reads it. A backslash before an opening brace outside a reference gives the brace as
 * a character, so that brace never starts a reference.
 * <p>
 * The reader does not compare the step ID with the steps of a file: the check of a file does that. It examines the path
 * with {@link InvokerPath}. A text comes from an uploaded file and can be megabytes long, so the reader reads it once,
 * from left to right, without recursion, and no result holds a part of an incorrect text.
 *
 * @param stepId the ID of the authentication step, as the text gives it
 * @param path   the path in the response of the step
 */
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

	/** The index of the first character after the opening brace and the {@code #}. */
	private static final int AFTER_START = 2;

	public StepReference {
		Objects.requireNonNull(stepId, "stepId");
		Objects.requireNonNull(path, "path");
	}

	/**
	 * Reads a text that must be exactly 1 step reference, for example the text of a step item or a {@code lifetime}.
	 * When the text has a step reference with text before or after it, the result is {@link ExtraText}, whatever the
	 * reference holds.
	 *
	 * @param text the text of the file
	 * @return the step reference, or the reason why the text is not exactly 1 correct step reference
	 */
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

	/**
	 * @return the index of the first opening brace that no backslash escapes and that a {@code #} follows; -1 when the
	 *         text has none. A backslash before an opening brace or a colon goes past both characters, as the reader of
	 *         the placeholders does.
	 */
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

	/**
	 * Finds the closing brace of the opening brace at the index 0 in 1 pass. An opening brace raises the depth and a
	 * closing brace lowers it, and the closing brace that makes the depth 0 is the end. The path starts after the first
	 * dot, and in the path a brace in a quoted text does not count. A quote opens a quoted text only inside a bracket,
	 * so the reader also counts the depth of the brackets outside a quoted text, and a quote in a name in dot notation
	 * opens nothing. The same quote closes the quoted text, and a backslash in a quoted text goes past the next
	 * character, so an escaped quote does not close it.
	 *
	 * @return the index of the closing brace; -1 when the text has none
	 */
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

	/** @param inside the text between the opening <code>{#</code> and the closing brace */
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

	/** The result of {@link #read(String)}. Only {@link Found} holds a part of the text. */
	public sealed interface Reading permits Found, Incorrect, IncorrectPath, ExtraText {

	}

	/**
	 * The text is exactly 1 correct step reference.
	 *
	 * @param reference the step ID and the path
	 */
	public record Found(StepReference reference) implements Reading {

	}

	/**
	 * The text is no step reference: it has no unescaped <code>{#</code>, the reference has no closing brace, or it has
	 * no step ID or no path.
	 */
	public record Incorrect() implements Reading {

	}

	/** The text has the form of 1 step reference, and its path is outside the path dialect of {@link InvokerPath}. */
	public record IncorrectPath() implements Reading {

	}

	/** The text has a step reference, and more text before it or after its closing brace. */
	public record ExtraText() implements Reading {

	}

}
