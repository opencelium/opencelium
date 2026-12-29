package io.opencelium.execution.engine.flow;

import io.opencelium.common.workflow.OrderEntry;

public interface ConditionCalculation {

	boolean runsAScript(String alias);

	/**
	 * Must also end the reads of the nodes in the branch that does not execute, so that the run keeps no values for
	 * them. The IFs of 2 branches of a Parallel can call it at the same time.
	 */
	ConditionOutcome calculate(OrderEntry.If entry);

}
