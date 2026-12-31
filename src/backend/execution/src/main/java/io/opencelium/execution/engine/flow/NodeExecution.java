package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.node.RunWait;

public interface NodeExecution {

	/**
	 * The nodes of 2 branches of a Parallel can execute at the same time, and also 1 node in 2 rounds of a LOOP.
	 * {@code rounds} goes from the outermost LOOP to the innermost one. A node with a connector already has the turn of
	 * its first request.
	 */
	NodeOutcome execute(String alias, List<Integer> rounds, RunWait wait, RequestTurn turn);

}
