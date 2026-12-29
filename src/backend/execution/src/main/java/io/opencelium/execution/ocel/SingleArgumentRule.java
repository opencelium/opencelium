package io.opencelium.execution.ocel;

import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

/** The rule of a function with 1 argument that accepts no value with the secret mark. */
@FunctionalInterface
interface SingleArgumentRule {

	/**
	 * @param argument the JSON value of the argument as {@link ValueAnswer.Value} describes it, without the secret mark.
	 *                 The rule does not change it, because other calculations can read it at the same time.
	 */
	Object resultOf(Object argument, FunctionArgument place, CalculationMeter meter);

}
