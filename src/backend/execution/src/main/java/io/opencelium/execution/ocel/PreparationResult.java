package io.opencelium.execution.ocel;

public sealed interface PreparationResult {

	record Prepared(PreparedExpression expression) implements PreparationResult {

	}

	record IncorrectExpression(ExpressionError error, int position) implements PreparationResult {

	}

	record IncorrectReference(int position) implements PreparationResult {

	}

}
