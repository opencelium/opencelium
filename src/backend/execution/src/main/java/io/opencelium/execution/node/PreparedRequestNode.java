package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

public record PreparedRequestNode(String alias, String path, PreparedRequest request, FilledRequest filledRequest,
		RequestLimits limits, boolean hasOwnTimeLimit, @Nullable NodeRetry retry) implements PreparedNode {

	public PreparedRequestNode(String alias, String path, PreparedRequest request, FilledRequest filledRequest,
			RequestLimits limits, boolean hasOwnTimeLimit) {
		this(alias, path, request, filledRequest, limits, hasOwnTimeLimit, null);
	}

	@Override
	public List<WorkflowReference> references() {
		return List.of();
	}

	@Override
	public List<WorkflowReference> elementReferences() {
		throw new UnsupportedOperationException();
	}

}
