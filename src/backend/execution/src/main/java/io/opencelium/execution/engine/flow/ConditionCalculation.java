package io.opencelium.execution.engine.flow;

import io.opencelium.common.workflow.OrderEntry;

/**
 * Calculates the conditions of 1 run for its {@link Flow}. The flow knows no expression, no script and no value of the run,
 * so the part of the engine that starts a flow gives the implementation.
 */
public interface ConditionCalculation {

	/**
	 * Tells if an IF is a node with an open script during its condition. The flow asks before the start of the IF, because
	 * such an IF must have 1 of the places of the open nodes first.
	 *
	 * @param alias the alias of the IF
	 * @return {@code true} when the condition is a script, {@code false} for an expression
	 */
	boolean runsAScript(String alias);

	/**
	 * Calculates the condition of 1 IF with the values of the run. After it, no node reads a value for the IF or for the
	 * branch that does not execute, so the run can delete the values that only they read. The flow calls it 1 time for each
	 * IF that starts, on the thread of the IF, and the IFs of 2 branches of a Parallel can call it at the same time. An
	 * exception or an error is an internal error of the engine.
	 *
	 * @param entry the entry of the IF in the order of the workflow, with the entries of its 2 branches
	 * @return the truth value of the condition, its errors, or its end by the stop of the run
	 */
	ConditionOutcome calculate(OrderEntry.If entry);

}
