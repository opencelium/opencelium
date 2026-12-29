package io.opencelium.execution.ocel;

@FunctionalInterface
interface FunctionRule {

	/** Must examine an argument completely before it reads the next one, so that the first error counts. */
	Object resultOf(FunctionArguments arguments, CalculationMeter meter);

}
