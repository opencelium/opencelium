package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;

public sealed interface PreparedNode extends NodePreparationResult
		permits PreparedRequestNode, OpenRequestNode, PreparedOperationNode {

	String alias();

	String path();

	/**
	 * The run keeps no value for another reference, and a question for one is an error of the engine. So the list must
	 * have each reference of the node, also one that a calculation possibly does not read.
	 */
	List<WorkflowReference> references();

	/**
	 * The run keeps a value for each element of their source list. The list also has {@code failed} of each node whose
	 * rounds or requests are the source list, because this value tells which of them give no element.
	 */
	List<WorkflowReference> elementReferences();

}
