package io.opencelium.execution.testsupport.fixture;

import java.math.BigInteger;
import java.util.Collections;
import java.util.List;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.PreparationResult.Prepared;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** Prepares and calculates an expression from its text, as the engine does it for a field of a node. */
public final class CalculationFixture {

	/** A number with the most digits that a calculation reads in a text. The read of 1 such text needs some microseconds. */
	private static final String LONGEST_NUMBER = "1".repeat(1000);

	/**
	 * A comparison that needs much more than 1 second with the values of {@link #longComparison()}, so that only a limit
	 * or an interrupt ends it in a test.
	 */
	public static final String LONG_COMPARISON = "{#global.texts} == {#global.numbers}";

	private CalculationFixture() {
	}

	/**
	 * @return the values of {@link #LONG_COMPARISON}: 5 million equal numbers, on the left side as texts. Each list has 1
	 *         number many times, so the values need almost no memory in the test. The memory limit of the calculation must
	 *         be high.
	 */
	public static FakeRunValues longComparison() {
		return new FakeRunValues().withValue("{#global.texts}", Collections.nCopies(5_000_000, LONGEST_NUMBER))
			.withValue("{#global.numbers}", Collections.nCopies(5_000_000, new BigInteger(LONGEST_NUMBER)));
	}

	/** @return the prepared expression of the text of 1 correct expression */
	public static PreparedExpression prepared(String expression) {
		return assertInstanceOf(Prepared.class, PreparedExpression.prepare(expression)).expression();
	}

	/** @return the result of the expression as the condition of an IF */
	public static CalculationResult<Boolean> condition(String expression, RunValues values) {
		return new Calculation().condition(prepared(expression), values);
	}

	/** @return the result of the expression as the items of a LOOP */
	public static CalculationResult<List<?>> items(String expression, RunValues values) {
		return new Calculation().items(prepared(expression), values);
	}

	/** @return the result of the expression as the value of a field that accepts each JSON value */
	public static CalculationResult<Object> value(String expression, RunValues values) {
		return new Calculation().value(prepared(expression), values);
	}

	/** @return the result of the expression as the condition of an IF, in the limits */
	public static CalculationResult<Boolean> condition(String expression, RunValues values, CalculationLimits limits) {
		return new Calculation().condition(prepared(expression), values, limits);
	}

	/** @return the result of the expression as the items of a LOOP, in the limits */
	public static CalculationResult<List<?>> items(String expression, RunValues values, CalculationLimits limits) {
		return new Calculation().items(prepared(expression), values, limits);
	}

	/** @return the result of the expression as the value of a field that accepts each JSON value, in the limits */
	public static CalculationResult<Object> value(String expression, RunValues values, CalculationLimits limits) {
		return new Calculation().value(prepared(expression), values, limits);
	}

}
