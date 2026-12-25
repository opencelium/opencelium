package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;

/** A node after its preparation, for each of its executions in a run. Each node type has its own form. */
public sealed interface PreparedNode extends NodePreparationResult
		permits PreparedRequestNode, OpenRequestNode, PreparedOperationNode {

	/** @return the alias of the node */
	String alias();

	/** @return the JSON Pointer of the node in the workflow */
	String path();

	/**
	 * Tells which data of the run the node reads, for the list of the readers. The text that an escape gives and a quoted
	 * text of an expression are no reference.
	 *
	 * @return each reference in the fields of the node, also in their expressions; empty for a node with fixed values
	 */
	List<WorkflowReference> references();

}
