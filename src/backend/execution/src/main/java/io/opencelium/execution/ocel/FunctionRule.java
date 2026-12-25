package io.opencelium.execution.ocel;

import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

/** The rule of a function with 1 argument, which gives the result for each value of the argument. */
@FunctionalInterface
interface FunctionRule {

	/**
	 * @param argument the JSON value of the argument as {@link ValueAnswer.Value} describes it, without the secret mark.
	 *                 The rule does not change it, because other calculations can read it at the same time.
	 * @param place    the place of the argument, for an error
	 * @param meter    counts the memory of each value that the rule makes, and the steps of its work
	 * @return the JSON value of the function
	 * @throws FailedCalculationException when the function does not accept the argument, or above a limit
	 */
	Object resultOf(Object argument, FunctionArgument place, CalculationMeter meter);

}
