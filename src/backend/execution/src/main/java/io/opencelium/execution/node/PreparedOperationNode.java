package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.WorkflowReference;

record PreparedOperationNode(String alias, String path, NodeFields fields, NodeConnector connector, PathLimits limits,
		CalculationLimits calculationLimits, int maxPages) implements PreparedNode {

	@Override
	public List<WorkflowReference> references() {
		return fields.references();
	}

	/** Without the fields and the connector, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "PreparedOperationNode[alias=" + alias + ", path=" + path + "]";
	}

}
