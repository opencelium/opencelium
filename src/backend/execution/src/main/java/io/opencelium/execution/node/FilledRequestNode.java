package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

/**
 * A {@code request} node with all values of 1 execution. It has no connector, so its request is ready to send. The fill
 * gives this form only to a node without a secret in its headers. For another node, the send makes it directly before the
 * request.
 *
 * @param alias         the alias of the node
 * @param path          the JSON Pointer of the node in the workflow
 * @param round         the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for
 *                      a node outside a LOOP
 * @param request       the request of this execution
 * @param filledRequest the field {@code request} of the node with its values, for the execution data
 * @param limits        the limits of the request
 */
record FilledRequestNode(String alias, String path, List<Integer> round, PreparedRequest request,
		FilledRequest filledRequest, RequestLimits limits) implements FilledNode {

	/** Copies the rounds, so that the node does not change after its constructor. */
	FilledRequestNode {
		round = List.copyOf(round);
	}

	/** Without the request and the values of the run: they can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "FilledRequestNode[alias=" + alias + ", path=" + path + ", round=" + round + "]";
	}

}
