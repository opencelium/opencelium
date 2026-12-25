package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

/**
 * A {@code request} node with fixed values after its preparation. It has no connector and no value of the run, so its
 * request is the same for each execution.
 *
 * @param alias         the alias of the node
 * @param path          the JSON Pointer of the node in the workflow
 * @param request       the request of the node
 * @param filledRequest the field {@code request} of the node, for the execution data
 * @param limits        the limits of each request of the node
 */
public record PreparedRequestNode(String alias, String path, PreparedRequest request, FilledRequest filledRequest,
		RequestLimits limits) implements PreparedNode {

	@Override
	public List<WorkflowReference> references() {
		return List.of();
	}

}
