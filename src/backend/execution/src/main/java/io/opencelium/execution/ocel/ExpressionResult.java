package io.opencelium.execution.ocel;

/**
 * The result of the read of 1 expression: its tree, or 1 error. A text of a node can be a credential, so no type of this
 * package shows a part of the expression in its text form.
 */
public sealed interface ExpressionResult {

	/**
	 * A correct expression.
	 *
	 * @param tree the parts of the expression in the order of their calculation
	 */
	record Correct(Expression tree) implements ExpressionResult {

	}

	/**
	 * An incorrect expression.
	 *
	 * @param error    the kind of the error
	 * @param position the index of the first incorrect character, from 0; the length of the text for a missing end. For an
	 *                 incorrect function, it is the start of the function, and for an incorrect pattern, it is the start
	 *                 of the value after the operator. Above a limit, it is 0 for too many characters, and the start of
	 *                 the first part above each other limit. A character is 1 UTF-16 unit, as in a JavaScript text.
	 */
	record Incorrect(ExpressionError error, int position) implements ExpressionResult {

	}

}
