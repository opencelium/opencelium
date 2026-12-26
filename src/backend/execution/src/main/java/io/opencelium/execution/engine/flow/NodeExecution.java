package io.opencelium.execution.engine.flow;

/**
 * Executes the nodes of 1 run for its {@link Flow}. The flow knows only the aliases and the order of the nodes, so the part
 * of the engine that starts a flow gives the implementation.
 */
public interface NodeExecution {

	/**
	 * Executes 1 node and waits for its end. It also keeps the values of the node that later nodes read. The flow calls it 1
	 * time or less for each node, on the thread of the node, and the nodes of 2 branches of a Parallel can execute at the
	 * same time. An exception or an error is an internal error of the engine.
	 *
	 * @param alias the alias of the node in the order of the workflow
	 * @return the result of the node
	 */
	NodeOutcome execute(String alias);

}
