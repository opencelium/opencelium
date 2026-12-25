package io.opencelium.execution.ocel;

import java.util.List;
import java.util.function.Function;
import java.util.function.LongSupplier;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.ocel.PartValue.Present;
import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

/**
 * Calculates the value of an expression with the values of 1 node, in the limits of its run. It goes from left to right,
 * stops at the first error, and asks for a value only when it must have that value. It has 1 operation for each kind of a
 * field, so each caller gets only a value that its field permits. One more operation gives the text of a value, for a node
 * that writes the value into a text.
 * <p>
 * A calculation runs on the thread of its caller, which is the virtual thread of the node. During a long calculation, the
 * threads of the other runs get the processor again and again.
 * <p>
 * An exception of {@link RunValues} is an error of the engine or the end of a cancelled node, and each operation lets it
 * pass.
 */
public final class Calculation {

	/** A value that a node writes into a text gets the errors of the function, but it is in no part of an expression. */
	private static final FunctionArgument VALUE_IN_A_TEXT = new FunctionArgument(ExpressionFunction.TEXT.text(), 0);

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
	 * Calculations that share a part of the memory of 1 process. An application has 1 object of this class, so the part is
	 * for all of its calculations.
	 *
	 * @param nanoTime     the clock of the time limit, which gives nanoseconds as {@link System#nanoTime()} does
	 * @param maxHeapBytes the memory of the process: the largest size of the heap of the JVM, in bytes. All calculations of
	 *                     this object at the same time use a quarter of it or less, also with higher limits. A calculation
	 *                     starts with a small fixed part. When it needs more, it stops, waits until the memory of its full
	 *                     limit is free, and starts again. The wait does not count as its time, and only an interrupt of the
	 *                     thread ends it.
	 */
	public Calculation(LongSupplier nanoTime, long maxHeapBytes) {
		this(nanoTime);
	}

	/**
	 * Calculates the condition of an IF.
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
		return resultOf(expression, values, limits, tree -> new Calculated<>(tree.condition(), false));
	}

	/**
	 * Calculates the items of a LOOP.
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
		return resultOf(expression, values, limits, tree -> new Calculated<>(tree.items(), false));
	}

	/**
	 * Calculates the value of a field that accepts each JSON value.
	 *
	 * @param expression the expression of the field
	 * @param values     the values of the node with the field
	 * @param limits     the limits of the calculation
	 * @return the JSON value, as {@link ValueAnswer.Value} describes it, or an error, also for a calculation above a limit
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted, because the node is
	 *                                                    cancelled. The thread keeps its interrupt flag.
	 */
	public CalculationResult<Object> value(PreparedExpression expression, RunValues values, CalculationLimits limits) {
		return resultOf(expression, values, limits, tree -> {
			Present present = tree.value();
			return new Calculated<>(present.value(), present.secret());
		});
	}

	/**
	 * Gives the text of a value as the function {@code text} does, for a value that a node writes into a text. A text stays
	 * the same, and each other value gives its compact JSON text, with each digit of a number and without an exponent. The
	 * text of a value with the secret mark has the mark too.
	 *
	 * @param value  the value, which can come from an answer of the run or from a calculation
	 * @param limits the limits, which are the ones of a calculation
	 * @return the text, or an error at the position 0: for {@code null}, for a number with too many digits, for a value
	 *         with too many levels, and above a limit
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted, because the node is
	 *                                                    cancelled. The thread keeps its interrupt flag.
	 */
	public CalculationResult<String> text(ValueAnswer.Value value, CalculationLimits limits) {
		return resultOf(limits, meter -> {
			meter.addValue(value.value(), VALUE_IN_A_TEXT.position());
			return new Calculated<>(ValueText.ofEachType(value.value(), VALUE_IN_A_TEXT, meter), value.secret());
		});
	}

	private <T> CalculationResult<T> resultOf(PreparedExpression expression, RunValues values, CalculationLimits limits,
			Function<TreeCalculation, Calculated<T>> calculation) {
		return resultOf(limits, meter -> calculation.apply(new TreeCalculation(expression, values, meter)));
	}

	private <T> CalculationResult<T> resultOf(CalculationLimits limits,
			Function<CalculationMeter, Calculated<T>> calculation) {
		CalculationMeter meter = new CalculationMeter(limits, nanoTime);
		CalculationResult<T> result;
		try {
			result = calculation.apply(meter);
		}
		catch (FailedCalculationException failed) {
			result = failed.result();
		}
		// A small calculation ends before its first look at the interrupt, and a cancelled node gets no result.
		meter.checkInterrupt();
		return result;
	}

}
