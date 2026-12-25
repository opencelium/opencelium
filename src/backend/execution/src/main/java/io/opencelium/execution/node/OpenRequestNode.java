package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.RequestLimits;

/**
 * A {@code request} node with 1 or more values of the run after its preparation. Each execution makes its own request.
 *
 * @param alias             the alias of the node
 * @param path              the JSON Pointer of the node in the workflow
 * @param fields            the fields of the node
 * @param limits            the limits of each request of the node
 * @param calculationLimits the limits of each value of the run
 */
record OpenRequestNode(String alias, String path, NodeFields fields, RequestLimits limits,
		CalculationLimits calculationLimits) implements PreparedNode {

	@Override
	public List<WorkflowReference> references() {
		return fields.references();
	}

	/** Only the alias and the path: a field of the node can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "OpenRequestNode[alias=" + alias + ", path=" + path + "]";
	}

}
