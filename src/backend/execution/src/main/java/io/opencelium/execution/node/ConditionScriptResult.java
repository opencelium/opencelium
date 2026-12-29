package io.opencelium.execution.node;

public sealed interface ConditionScriptResult permits ConditionScriptResult.OfAValue, IncorrectNode {

	/** After a stop, the run must not use the value, and a value that the condition refuses is then no error. */
	sealed interface OfAValue extends ConditionScriptResult {

	}

	record TruthValue(boolean value) implements OfAValue {

	}

	record RefusedValue(IncorrectNode error) implements OfAValue {

	}

}
