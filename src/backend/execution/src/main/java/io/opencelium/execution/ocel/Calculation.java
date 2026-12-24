package io.opencelium.execution.ocel;

import java.util.List;

/**
 * Calculates the value of an expression with the values of 1 node. It goes from left to right, stops at the first error,
 * and asks for a value only when it must have that value. It has 1 operation for each kind of a field, so each caller
 * gets only a value that its field permits.
 * <p>
 * An exception of {@link RunValues} is an error of the engine or the end of a cancelled node, and each operation lets it
 * pass.
 */
public final class Calculation {

	/**
	 * Calculates the condition of an IF.
	 *
	 * @param expression the condition
	 * @param values     the values of the node with the condition
	 * @return the truth value; an error for each other value, and for a value with the secret mark
	 */
	public CalculationResult<Boolean> condition(PreparedExpression expression, RunValues values) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Calculates the items of a LOOP.
	 *
	 * @param expression the items
	 * @param values     the values of the LOOP node
	 * @return the element of each round, which can be {@code null}; an empty list for the value {@code null}. An error for
	 *         each value that is no list, and for a value with the secret mark.
	 */
	public CalculationResult<List<?>> items(PreparedExpression expression, RunValues values) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Calculates the value of a field that accepts each JSON value.
	 *
	 * @param expression the expression of the field
	 * @param values     the values of the node with the field
	 * @return the JSON value, as {@link ValueAnswer.Value} describes it, or an error
	 */
	public CalculationResult<Object> value(PreparedExpression expression, RunValues values) {
		throw new UnsupportedOperationException();
	}

}
