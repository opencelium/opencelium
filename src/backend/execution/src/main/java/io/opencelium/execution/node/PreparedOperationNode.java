package io.opencelium.execution.node;

import java.time.Duration;
import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.WorkflowReference;

record PreparedOperationNode(String alias, String path, NodeFields fields, NodeConnector connector, PathLimits limits,
		CalculationLimits calculationLimits, int maxPages, @Nullable Duration timeLimit, @Nullable NodeRetry retry,
		@Nullable ListSplit split) implements PreparedNode {

	@Override
	public List<WorkflowReference> references() {
		return split == null ? fields.references() : split.withoutTheElementForm(fields).references();
	}

	@Override
	public List<WorkflowReference> elementReferences() {
		return split == null ? List.of() : split.elementReferences();
	}

	/** Without the fields and the connector, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "PreparedOperationNode[alias=" + alias + ", path=" + path + "]";
	}

}
