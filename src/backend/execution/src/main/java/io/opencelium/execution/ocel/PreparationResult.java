package io.opencelium.execution.ocel;

/** The result of the preparation of 1 expression. No kind shows a part of the expression in its text form. */
public sealed interface PreparationResult {

	/** A correct expression. */
	record Prepared(PreparedExpression expression) implements PreparationResult {

	}

	/** An expression that does not follow the language. */
	record IncorrectExpression(ExpressionError error, int position) implements PreparationResult {

	}

	/** An expression that follows the language, but 1 of its references has a wrong form. */
	record IncorrectReference(int position) implements PreparationResult {

	}

}
