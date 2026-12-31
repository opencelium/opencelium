package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.RequestLimits;

record OpenRequestNode(String alias, String path, NodeFields fields, RequestLimits limits, boolean hasOwnTimeLimit,
		@Nullable NodeRetry retry, CalculationLimits calculationLimits, @Nullable ListSplit split)
		implements PreparedNode {

	@Override
	public List<WorkflowReference> references() {
		return fields.references();
	}

	@Override
	public List<WorkflowReference> elementReferences() {
		throw new UnsupportedOperationException();
	}

	/** Without the fields, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "OpenRequestNode[alias=" + alias + ", path=" + path + "]";
	}

}
