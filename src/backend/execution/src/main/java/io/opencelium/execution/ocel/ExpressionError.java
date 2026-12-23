package io.opencelium.execution.ocel;

/** The kinds of the errors of an expression. */
public enum ExpressionError {

	/** The expression is empty, or it does not follow the language. */
	SYNTAX,

	/** A function is unknown, or it has a wrong number of arguments. */
	FUNCTION,

	/** The value after {@code matches} is not a correct pattern. */
	PATTERN,

	/**
	 * The expression has too many characters, or too many parentheses, lists and functions in each other. Or a number in it
	 * has too many digits. Or a pattern in it has too many characters or needs too much of the stack, or the
	 * patterns together have too many characters or a size that is too large.
	 */
	OUTSIDE_LIMITS

}
