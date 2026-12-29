package io.opencelium.execution.engine.flow;

import java.util.List;

public interface NodeExecution {

	/** The nodes of 2 branches of a Parallel can execute at the same time. */
	NodeOutcome execute(String alias);

	/** {@code rounds} goes from the outermost LOOP to the innermost one. It is empty outside each LOOP. */
	default NodeOutcome execute(String alias, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

}
