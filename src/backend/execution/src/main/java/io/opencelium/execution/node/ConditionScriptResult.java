package io.opencelium.execution.node;

/** The result of 1 run of a script that is the condition of an IF: the truth value of the condition, or its errors. */
public sealed interface ConditionScriptResult permits ConditionScriptResult.TruthValue, IncorrectNode {

	/**
	 * The script returned a truth value.
	 *
	 * @param value the value of the condition, which the branch of the IF shows
	 */
	record TruthValue(boolean value) implements ConditionScriptResult {

	}

}
