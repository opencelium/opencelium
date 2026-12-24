package io.opencelium.execution.node;

/** A node after its preparation, for each of its executions in a run. Each node type has its own form. */
public sealed interface PreparedNode extends NodePreparationResult
		permits PreparedRequestNode, PreparedOperationNode {

	/** @return the alias of the node */
	String alias();

	/** @return the JSON Pointer of the node in the workflow */
	String path();

}
