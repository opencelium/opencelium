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
 * An application must have only 1 object, the bean: the calculations of a second one would use another quarter of the
 * heap. The memory of a result counts only during its calculation, so a caller must limit the results that it keeps.
 */
@Component(Calculation.BEAN_NAME)
public final class Calculation {

	static final String BEAN_NAME = "executionCalculation";

	private static final FunctionArgument VALUE_IN_A_TEXT = new FunctionArgument(ExpressionFunction.TEXT.text(), 0);

	private static final FunctionArgument JSON_TEXT = new FunctionArgument(ExpressionFunction.PARSE_JSON.text(), 0);

	private final CalculationSteps steps;

	@Autowired
	public Calculation() {
		this(System::nanoTime);
	}

	Calculation(LongSupplier nanoTime) {
		this(nanoTime, Runtime.getRuntime().maxMemory());
	}

	public Calculation(LongSupplier nanoTime, long maxHeapBytes) {
		this.steps = new CalculationSteps(nanoTime, maxHeapBytes);
	}

	public CalculationResult<Boolean> condition(PreparedExpression expression, RunValues values,
			CalculationLimits limits) {
		return resultOf(expression, values, limits, tree -> new Calculated<>(tree.condition(), false));
	}

	public CalculationResult<List<?>> items(PreparedExpression expression, RunValues values, CalculationLimits limits) {
		return resultOf(expression, values, limits, tree -> new Calculated<>(tree.items(), false));
	}

	public CalculationResult<Object> value(PreparedExpression expression, RunValues values, CalculationLimits limits) {
		return resultOf(expression, values, limits, tree -> {
			Present present = tree.value();
			return new Calculated<>(present.value(), present.secret());
		});
	}

	/** Only for a small value that is no secret: it stays in memory while the operation waits for its memory. */
	public CalculationResult<String> text(ValueAnswer.Value value, CalculationLimits limits) {
		return steps.resultOf(limits, meter -> {
			meter.addValue(value.value(), VALUE_IN_A_TEXT.position());
			return new Calculated<>(ValueText.ofEachType(value.value(), VALUE_IN_A_TEXT, meter), value.secret());
		});
	}

	/** The result is {@code null} for the value {@code null}, which has no text: the caller decides what it writes. */
	public CalculationResult<String> text(PreparedExpression expression, RunValues values, CalculationLimits limits) {
		return steps.resultOf(limits, meter -> {
			Present present = new TreeCalculation(expression, values, meter).value();
			String text = present.value() == null ? null : ValueText.ofEachType(present.value(), VALUE_IN_A_TEXT, meter);
			return new Calculated<>(text, present.secret());
		});
	}

	public CalculationResult<Object> valueOfJson(String json, CalculationLimits limits) {
		return steps.resultOf(limits, meter -> new Calculated<>(ValueJson.valueOf(json, JSON_TEXT, meter), false));
	}

	private <T> CalculationResult<T> resultOf(PreparedExpression expression, RunValues values, CalculationLimits limits,
			Function<TreeCalculation, Calculated<T>> calculation) {
		return steps.resultOf(limits, meter -> calculation.apply(new TreeCalculation(expression, values, meter)));
	}

}
