package io.opencelium.execution.ocel;

import java.util.List;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.ocel.PartValue.Present;
import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

/**
 * Calculates the value of an expression with the values of 1 node, in the limits of its run. It goes from left to right,
 * stops at the first error, and asks for a value only when it must have that value. It has 1 operation for each kind of a
 * field, so each caller gets only a value that its field permits. One more operation gives the text of a value, for a node
 * that writes the value into a text. It has 2 forms: 1 for an expression, and 1 for a small value that the caller has.
 * {@link #valueOfJson} reads a JSON text in the same limits.
 * <p>
 * A calculation runs on the thread of its caller, which is the virtual thread of the node. During a long calculation, the
 * threads of the other runs get the processor again and again.
 * <p>
 * All calculations of 1 object share a quarter of the memory of the process. A calculation that needs much memory waits
 * until it is free, and a small calculation does not wait for a large one. {@link CalculationSteps} gives them the memory.
 * An application has only 1 object, the bean, because a second one would use a quarter of its own. Many threads use the
 * object at the same time. The share is only for the work: the memory of a result does not count after the end of its
 * calculation, so the caller limits the results that it keeps.
 * <p>
 * An exception of {@link RunValues} is an error of the engine or the end of a cancelled node, and each operation lets it
 * pass.
 */
@Component(Calculation.BEAN_NAME)
public final class Calculation {

	/** The name of the bean, in the form of the name of the other beans of the engine. */
	static final String BEAN_NAME = "executionCalculation";

	/** A value that a node writes into a text gets the errors of the function, but it is in no part of an expression. */
	private static final FunctionArgument VALUE_IN_A_TEXT = new FunctionArgument(ExpressionFunction.TEXT.text(), 0);

	/** A JSON text that a node reads gets the errors of the function, but it is in no part of an expression. */
	private static final FunctionArgument JSON_TEXT = new FunctionArgument(ExpressionFunction.PARSE_JSON.text(), 0);

	private final CalculationSteps steps;

	/** The calculations of the application, with the clock and the heap of this JVM. */
	@Autowired
	public Calculation() {
		this(System::nanoTime);
	}

	/**
	 * Calculations with the heap of this JVM as the memory of the process.
	 *
	 * @param nanoTime the clock of the time limit, which gives nanoseconds as {@link System#nanoTime()} does
	 */
	Calculation(LongSupplier nanoTime) {
		this(nanoTime, Runtime.getRuntime().maxMemory());
	}

	/**
	 * @param nanoTime     the clock of the time limit, which gives nanoseconds as {@link System#nanoTime()} does
	 * @param maxHeapBytes the memory of the process: the largest size of the heap of the JVM, in bytes. All calculations of
	 *                     this object at the same time use a quarter of it or less, also with higher limits. A calculation
	 *                     starts with a small fixed part. When it needs more, it stops, waits until the memory of its full
	 *                     limit is free, and starts again. The wait does not count as its time, and only an interrupt of the
	 *                     thread ends it.
	 */
	public Calculation(LongSupplier nanoTime, long maxHeapBytes) {
		this.steps = new CalculationSteps(nanoTime, maxHeapBytes);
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
	 * <p>
	 * This form is for a small value, for example a number that is an element of a list. The caller has the value before the
	 * call. So the value, and also the list of an element, stays in memory while this operation waits, and the share of the
	 * calculations does not count it during the wait. A small value can wait too. So
	 * {@link #text(PreparedExpression, RunValues, CalculationLimits)} is the form for a value that can be large, and for a
	 * value with the secret mark, which is then in memory only when the calculation uses it.
	 *
	 * @param value  the value, which can come from an answer of the run or from a calculation
	 * @param limits the limits, which are the ones of a calculation
	 * @return the text, or an error at the position 0: for {@code null}, for a number with too many digits, for a value
	 *         with too many levels, and above a limit
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted, because the node is
	 *                                                    cancelled. The thread keeps its interrupt flag.
	 */
	public CalculationResult<String> text(ValueAnswer.Value value, CalculationLimits limits) {
		return steps.resultOf(limits, meter -> {
			meter.addValue(value.value(), VALUE_IN_A_TEXT.position());
			return new Calculated<>(ValueText.ofEachType(value.value(), VALUE_IN_A_TEXT, meter), value.secret());
		});
	}

	/**
	 * Calculates an expression and gives the text of its value, for a node that writes the value into a text. The text is
	 * the one of {@link #text(ValueAnswer.Value, CalculationLimits)}. The value and its text are 1 calculation with 1 memory
	 * limit. When the calculation waits for its memory, it holds no value: it asks for the value again after the wait. So
	 * many nodes can wait at the same time, also for large values.
	 *
	 * @param expression the expression, for example only 1 reference
	 * @param values     the values of the node with the text
	 * @param limits     the limits of the calculation
	 * @return the text, or an error of the expression or of the text. The value {@code null} has no text and is no error
	 *         here: the result is {@code null}, and the caller decides what it writes.
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted, because the node is
	 *                                                    cancelled. The thread keeps its interrupt flag.
	 */
	public CalculationResult<String> text(PreparedExpression expression, RunValues values, CalculationLimits limits) {
		return steps.resultOf(limits, meter -> {
			Present present = new TreeCalculation(expression, values, meter).value();
			String text = present.value() == null ? null : ValueText.ofEachType(present.value(), VALUE_IN_A_TEXT, meter);
			return new Calculated<>(text, present.secret());
		});
	}

	/**
	 * Reads a JSON text as the function {@code parseJson} does, for a node that gets its value as such a text, for example
	 * from a script. The value can need many times the memory of the text, so it has the limits of a calculation. The text
	 * itself is in memory before the call, and the share of the calculations does not count it.
	 *
	 * @param json   the text
	 * @param limits the limits, which are the ones of a calculation
	 * @return the JSON value, as {@link ValueAnswer.Value} describes it, without the secret mark. An error at the position 0
	 *         for a text that is no JSON value, for a number with too many digits, for too many levels, and above a limit.
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted, because the node is
	 *                                                    cancelled. The thread keeps its interrupt flag.
	 */
	public CalculationResult<Object> valueOfJson(String json, CalculationLimits limits) {
		return steps.resultOf(limits, meter -> new Calculated<>(ValueJson.valueOf(json, JSON_TEXT, meter), false));
	}

	private <T> CalculationResult<T> resultOf(PreparedExpression expression, RunValues values, CalculationLimits limits,
			Function<TreeCalculation, Calculated<T>> calculation) {
		return steps.resultOf(limits, meter -> calculation.apply(new TreeCalculation(expression, values, meter)));
	}

}
