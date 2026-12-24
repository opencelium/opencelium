package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestProxy;

/**
 * The action of a node that sends a request. The engine prepares each node 1 time for a run, and it sends the prepared
 * node for each execution.
 */
@Component
public final class NodeAction {

	private final RequestClient client;

	/** @param client sends each request of a node */
	public NodeAction(RequestClient client) {
		this.client = client;
	}

	/**
	 * Prepares a {@code request} node with a fixed URL, fixed headers and a JSON body. It sends nothing. The field
	 * {@code body} with {@code null} is a body with the JSON value {@code null}; a node without the field has no body.
	 *
	 * @param input the data of the node that are the same for each execution
	 * @return the node for each of its executions
	 * @throws IllegalArgumentException when the node has a part that the action cannot send. The message is "The engine
	 *                                  cannot send the field request.path of the node createCI_1." with the field of the
	 *                                  part: {@code type} for another node type, {@code method}, {@code url},
	 *                                  {@code contentType}, {@code request.path} or {@code request.query} for a
	 *                                  parameter, {@code request.header}, or {@code request.body}, also for a body with
	 *                                  another format than JSON. The message and its cause show no value of the node.
	 */
	public PreparedNode prepare(NodeInput input) {
		throw new UnsupportedOperationException("not implemented");
	}

	/**
	 * Sends the request of the node 1 time and reads the full response.
	 *
	 * @param node  the prepared node
	 * @param round the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a
	 *              node outside a LOOP
	 * @param proxy gives the global proxy, or none. The action calls it for each request, because the request client
	 *              zeroes the proxy password after each send.
	 * @return the response, or the reason of the failed request
	 */
	public NodeResult send(PreparedNode node, List<Integer> round, Supplier<Optional<RequestProxy>> proxy) {
		throw new UnsupportedOperationException("not implemented");
	}

}
