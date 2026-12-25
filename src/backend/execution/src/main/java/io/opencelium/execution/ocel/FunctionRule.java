package io.opencelium.execution.ocel;

/** The rule of a function, which gives the result for each value of the arguments. */
@FunctionalInterface
interface FunctionRule {

	/**
	 * @param arguments the arguments. The rule reads them from left to right, and it examines each one completely before it
	 *                  reads the next one. It does not change a value, because other calculations can read it at the same
	 *                  time.
	 * @param meter     counts the memory of each value that the rule makes, and the steps of its work
	 * @return the JSON value of the function
	 * @throws FailedCalculationException when the function does not accept an argument, or above a limit
	 */
	Object resultOf(FunctionArguments arguments, CalculationMeter meter);

}
