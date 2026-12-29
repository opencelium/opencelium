package io.opencelium.execution.ocel;

public sealed interface ExpressionResult {

	record Correct(Expression tree) implements ExpressionResult {

	}

	/** An HTTP client gets {@code position}, which counts UTF-16 units, as a JavaScript text does. */
	record Incorrect(ExpressionError error, int position) implements ExpressionResult {

	}

}
