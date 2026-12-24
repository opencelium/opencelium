package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.request.FullOutcome;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestOutcome;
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
	 *                                  another format than JSON. A {@code request} that is no object gives
	 *                                  {@code request}. The message shows no value of the node, and the exception has no
	 *                                  cause.
	 */
	public PreparedNode prepare(NodeInput input) {
		return NodePreparation.of(input);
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
	 * @throws IllegalStateException when the external system answers with a status code that is no status code of HTTP,
	 *                               for example {@code 000}; the message shows no value
	 */
	public NodeResult send(PreparedNode node, List<Integer> round, Supplier<Optional<RequestProxy>> proxy) {
		FullOutcome outcome = client.sendForFullResponse(node.request(), node.limits(), proxy.get());
		if (outcome.reason() == null) {
			return new NodeResult.Done(outcome.response());
		}
		String message = RequestMessages.ofRequestNode(node.alias(), outcome.reason(), outcome.statusCode(),
				(int) node.limits().timeout().toSeconds());
		return new NodeResult.FailedRequest(node.alias(), round, node.path(), outcome.statusCode(),
				codeOf(outcome.reason()), message, outcome.response());
	}

	private static NodeErrorCode codeOf(RequestOutcome.Reason reason) {
		return switch (reason) {
			case PROXY -> NodeErrorCode.PROXY;
			case NO_CONNECTION -> NodeErrorCode.NO_CONNECTION;
			case TLS -> NodeErrorCode.TLS;
			case STATUS_CODE -> NodeErrorCode.STATUS_CODE;
			case TIMEOUT -> NodeErrorCode.TIMEOUT;
			case TOO_LARGE -> NodeErrorCode.TOO_LARGE;
			case ERROR_CONDITION, NO_VALUE ->
				throw new IllegalStateException("A request node has no error condition and no value path.");
		};
	}

}
