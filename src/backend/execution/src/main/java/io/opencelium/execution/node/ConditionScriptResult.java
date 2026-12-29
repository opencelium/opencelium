package io.opencelium.execution.node;

public sealed interface ConditionScriptResult permits ConditionScriptResult.TruthValue, IncorrectNode {

	record TruthValue(boolean value) implements ConditionScriptResult {

	}

}
