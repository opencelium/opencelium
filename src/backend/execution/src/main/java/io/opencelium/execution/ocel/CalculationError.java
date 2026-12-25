package io.opencelium.execution.ocel;

/** The kinds of the errors of a calculation. */
public enum CalculationError {

	/** The expression reads a value that the run does not have. */
	MISSING_VALUE,

	/** An operator or a function does not accept the type of a value. */
	WRONG_TYPE,

	/** An operator or a function accepts the type of a value, but not its content, for example a text that is no number. */
	INCORRECT_VALUE,

	/** The value of the expression is not one that a condition or the items of a LOOP can have. */
	WRONG_RESULT,

	/** A value with the secret mark is at a place that does not copy it. */
	SECRET_NOT_PERMITTED,

	/** A reference reads a part of a request that got the value of a secret global variable. */
	SECRET_IN_REQUEST,

	/**
	 * The calculation goes above the limit of its memory or of its time, or above the memory of all calculations of the
	 * process. Or the evaluation of the path of a reference goes above a limit, or a number in a text or the text of a
	 * number has too many digits. Or a value or a JSON text has too many levels, or the search with a pattern needs more of
	 * the stack than the thread has.
	 */
	ABOVE_LIMIT

}
