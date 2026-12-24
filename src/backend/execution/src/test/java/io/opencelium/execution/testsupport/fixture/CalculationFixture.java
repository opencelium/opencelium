package io.opencelium.execution.testsupport.fixture;

import java.util.List;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.PreparationResult.Prepared;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.ocel.RunValues;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** Prepares and calculates an expression from its text, as the engine does it for a field of a node. */
public final class CalculationFixture {

	private CalculationFixture() {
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

}
