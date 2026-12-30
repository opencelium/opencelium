package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

public record PreparedRequestNode(String alias, String path, PreparedRequest request, FilledRequest filledRequest,
		RequestLimits limits, boolean hasOwnTimeLimit) implements PreparedNode {

	@Override
	public List<WorkflowReference> references() {
		return List.of();
	}

}
