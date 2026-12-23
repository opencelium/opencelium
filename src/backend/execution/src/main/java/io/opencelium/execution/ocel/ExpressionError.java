package io.opencelium.execution.ocel;

/** The kinds of the errors of an expression. */
public enum ExpressionError {

	/** The expression is empty, or it does not follow the language. */
	SYNTAX,

	/** The expression has too many characters, or too many parentheses in each other. */
	OUTSIDE_LIMITS

}
