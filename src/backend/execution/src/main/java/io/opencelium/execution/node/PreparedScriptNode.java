package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;

/** A script node after its preparation, for each of its executions in a run. */
public final class PreparedScriptNode {

	/** Only {@link ScriptNodeAction#prepare} makes a prepared script node. */
	PreparedScriptNode() {
	}

	/**
	 * Tells which data of the run the node reads, for the list of the readers. The code has no reference.
	 *
	 * @return each reference in the inputs of the node, also in their expressions
	 */
	public List<WorkflowReference> references() {
		throw new UnsupportedOperationException();
	}

}
