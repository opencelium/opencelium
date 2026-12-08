package io.opencelium.execution.path;

/**
 * A step reference {@code {#stepId.path}} in the text of a private item: it names an authentication step and a path
 * in the response of that step, for example {@code {#login.body.$.access_token}}. The step ID is the text between
 * <code>{#</code> and the first dot, and the path is the text after that dot, up to the closing brace. The reference
 * ends at the brace that closes its opening brace: the reader counts the braces outside a quoted text of the path, so
 * a brace in a quoted name, for example <code>body.$['a}b']</code>, or in a quoted value of a filter does not end it,
 * and a quote that a backslash escapes does not end a quoted text. A backslash before an opening brace outside a
 * reference gives the brace as a character, so that brace never starts a reference.
 * <p>
 * The reader does not compare the step ID with the steps of a file: the check of a file does that. It examines the path
 * with {@link InvokerPath}. A text comes from an uploaded file and can be megabytes long, so the reader reads it once,
 * from left to right, without recursion, and no result holds a part of an incorrect text.
 *
 * @param stepId the ID of the authentication step, as the text gives it
 * @param path   the path in the response of the step
 */
public record StepReference(String stepId, InvokerPath path) {

	/**
	 * Reads a text that must be exactly 1 step reference, for example the text of a step item or a {@code lifetime}.
	 * When the text has a step reference with text before or after it, the result is {@link ExtraText}, whatever the
	 * reference holds.
	 *
	 * @param text the text of the file
	 * @return the step reference, or the reason why the text is not exactly 1 correct step reference
	 */
	public static Reading read(String text) {
		throw new UnsupportedOperationException("not implemented yet");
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
