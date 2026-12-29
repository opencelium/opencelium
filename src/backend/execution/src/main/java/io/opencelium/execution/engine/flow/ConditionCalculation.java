package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.workflow.OrderEntry;

public interface ConditionCalculation {

	boolean runsAScript(String alias);

	/**
	 * Must also end the reads of the nodes in the branch that does not execute, so that the run keeps no values for
	 * them. The IFs of 2 branches of a Parallel can call it at the same time.
	 */
	ConditionOutcome calculate(OrderEntry.If entry);

	/** {@code rounds} goes from the outermost LOOP to the innermost one. It is empty outside each LOOP. */
	default ConditionOutcome calculate(OrderEntry.If entry, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

}
