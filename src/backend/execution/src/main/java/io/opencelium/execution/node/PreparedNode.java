package io.opencelium.execution.node;

import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

/**
 * A node after its preparation, for each of its executions in a run.
 *
 * @param alias   the alias of the node
 * @param path    the JSON Pointer of the node in the workflow
 * @param request the request of the node
 * @param limits  the limits of each request of the node
 */
public record PreparedNode(String alias, String path, PreparedRequest request, RequestLimits limits)
		implements NodePreparationResult {

}
