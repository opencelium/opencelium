package io.opencelium.execution.ocel;

import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

@FunctionalInterface
interface SingleArgumentRule {

	Object resultOf(Object argument, FunctionArgument place, CalculationMeter meter);

}
