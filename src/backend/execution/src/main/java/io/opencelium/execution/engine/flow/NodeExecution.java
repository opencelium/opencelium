package io.opencelium.execution.engine.flow;

public interface NodeExecution {

	/** The nodes of 2 branches of a Parallel can execute at the same time. */
	NodeOutcome execute(String alias);

}
