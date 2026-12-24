package io.opencelium.execution.ocel;

/** The result of the preparation of 1 expression. No kind shows a part of the expression in its text form. */
public sealed interface PreparationResult {

	/**
	 * A correct expression.
	 *
	 * @param expression the expression for each calculation of the run
	 */
	record Prepared(PreparedExpression expression) implements PreparationResult {

	}

	/**
	 * An expression that does not follow the language.
	 *
	 * @param error    the kind of the error
	 * @param position the place of the error, as {@link ExpressionResult.Incorrect} describes it
	 */
	record IncorrectExpression(ExpressionError error, int position) implements PreparationResult {

	}

	/**
	 * An expression that follows the language, but 1 of its references has a wrong form.
	 *
	 * @param position the index of the opening brace of the first such reference
	 */
	record IncorrectReference(int position) implements PreparationResult {

	}

}
