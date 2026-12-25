package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * An {@code operation} node after its preparation. Its fields still have the values of the run open and the placeholders
 * of the items, because each execution can have other values. It holds no secret.
 *
 * @param alias             the alias of the node
 * @param path              the JSON Pointer of the node in the workflow
 * @param fields            the fields of the node
 * @param connector         the connector of the node
 * @param limits            the limits of the run
 * @param calculationLimits the limits of each value of the run
 * @param maxPages          the limit of the run for the pages of 1 list
 */
record PreparedOperationNode(String alias, String path, NodeFields fields, NodeConnector connector, PathLimits limits,
		CalculationLimits calculationLimits, int maxPages) implements PreparedNode {

	@Override
	public List<WorkflowReference> references() {
		return fields.references();
	}

	/** Only the alias and the path: a field of the node can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "PreparedOperationNode[alias=" + alias + ", path=" + path + "]";
	}

}
