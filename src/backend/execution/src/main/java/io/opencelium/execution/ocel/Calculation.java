package io.opencelium.execution.ocel;

import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.ocel.PartValue.Present;

/**
 * Calculates the value of an expression with the values of 1 node. It goes from left to right, stops at the first error,
 * and asks for a value only when it must have that value. It has 1 operation for each kind of a field, so each caller
 * gets only a value that its field permits.
 * <p>
 * An exception of {@link RunValues} is an error of the engine or the end of a cancelled node, and each operation lets it
 * pass.
 */
public final class Calculation {

	private final LongSupplier nanoTime;

	/** Uses the clock of this JVM for the time limit. */
	public Calculation() {
		this(System::nanoTime);
	}

	/** @param nanoTime the clock of the time limit, which gives nanoseconds as {@link System#nanoTime()} does */
	Calculation(LongSupplier nanoTime) {
		this.nanoTime = nanoTime;
	}

	/**
	 * Calculates the condition of an IF.
	 *
	 * @param expression the condition
	 * @param values     the values of the node with the condition
	 * @return the truth value; an error for each other value, and for a value with the secret mark
	 */
	public CalculationResult<Boolean> condition(PreparedExpression expression, RunValues values) {
		return resultOf(() -> new Calculated<>(new TreeCalculation(expression, values).condition(), false));
	}

	/**
	 * Calculates the condition of an IF in the limits of a run.
	 *
	 * @param expression the condition
	 * @param values     the values of the node with the condition
	 * @param limits     the limits of the calculation
	 * @return the truth value; an error for each other value, for a value with the secret mark, and for a calculation above
	 *         a limit
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted, because the node is
	 *                                                    cancelled. The thread keeps its interrupt flag.
	 */
	public CalculationResult<Boolean> condition(PreparedExpression expression, RunValues values,
			CalculationLimits limits) {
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
		return resultOf(() -> new Calculated<>(new TreeCalculation(expression, values).items(), false));
	}

	/**
	 * Calculates the items of a LOOP in the limits of a run.
	 *
	 * @param expression the items
	 * @param values     the values of the LOOP node
	 * @param limits     the limits of the calculation
	 * @return the element of each round, which can be {@code null}; an empty list for the value {@code null}. An error for
	 *         each value that is no list, for a value with the secret mark, and for a calculation above a limit.
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted, because the node is
	 *                                                    cancelled. The thread keeps its interrupt flag.
	 */
	public CalculationResult<List<?>> items(PreparedExpression expression, RunValues values, CalculationLimits limits) {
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
		return resultOf(() -> {
			Present present = new TreeCalculation(expression, values).value();
			return new Calculated<>(present.value(), present.secret());
		});
	}

	/**
	 * Calculates the value of a field that accepts each JSON value, in the limits of a run.
	 *
	 * @param expression the expression of the field
	 * @param values     the values of the node with the field
	 * @param limits     the limits of the calculation
	 * @return the JSON value, as {@link ValueAnswer.Value} describes it, or an error, also for a calculation above a limit
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted, because the node is
	 *                                                    cancelled. The thread keeps its interrupt flag.
	 */
	public CalculationResult<Object> value(PreparedExpression expression, RunValues values, CalculationLimits limits) {
		throw new UnsupportedOperationException();
	}

	private static <T> CalculationResult<T> resultOf(Supplier<Calculated<T>> calculation) {
		try {
			return calculation.get();
		}
		catch (FailedCalculationException failed) {
			return failed.result();
		}
	}

}
