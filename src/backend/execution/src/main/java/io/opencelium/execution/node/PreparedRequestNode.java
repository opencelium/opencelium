package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

/**
 * A {@code request} node after its preparation. It has no connector, so its request is the same for each execution.
 *
 * @param alias   the alias of the node
 * @param path    the JSON Pointer of the node in the workflow
 * @param request the request of the node
 * @param limits  the limits of each request of the node
 */
public record PreparedRequestNode(String alias, String path, PreparedRequest request, RequestLimits limits)
		implements PreparedNode {

	@Override
	public List<WorkflowReference> references() {
		throw new UnsupportedOperationException("The references of a prepared node have no implementation yet.");
	}

}
