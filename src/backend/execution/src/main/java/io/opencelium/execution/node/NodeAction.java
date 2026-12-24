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
	 * Prepares a {@code request} node whose method, URL, parameters, headers and body are fixed. It sends nothing. The
	 * body is JSON, a form or a text. A node without the field {@code body} has no body, and a JSON body can be the JSON
	 * value {@code null}.
	 * <p>
	 * An incorrect field gives an error, and the result has the errors of all fields together, 100 or less:
	 * <ul>
	 * <li>{@code method}: a text that is no token of HTTP, and {@code CONNECT} and {@code TRACE} in each case of the
	 * letters.</li>
	 * <li>{@code url}: a URL without an address, and a URL with a username or a password.</li>
	 * <li>{@code contentType}: a character that a header cannot have, when the field goes out as a header.</li>
	 * <li>A path parameter: an empty text, {@code .}, {@code ..}, {@code null}, a list and an object.</li>
	 * <li>A query parameter and a field of a form: an object, and a list with an object or a list in it.</li>
	 * <li>A header: a list, an object, a name that is no token of HTTP, a character that a header cannot have, and a
	 * second header with the same name in another case. A header that the HTTP client writes itself gives no error.</li>
	 * <li>The body: a form that is no object, a text body that is {@code null}, a list or an object, and a JSON body with
	 * more levels than a run accepts.</li>
	 * <li>A parameter, a header, a field of a form and a text body: a number whose text without an exponent has more than
	 * 1000 digits.</li>
	 * <li>The field that gives the format of the body, {@code contentType} or the header {@code Content-Type}: XML and
	 * multipart.</li>
	 * <li>A parameter, a header or a field of a form: the one with which the parameters, the headers and the form have
	 * more than {@value io.opencelium.execution.request.RequestLimits#MAX_CHARACTERS} characters together in the request.
	 * The action examines no field after it, so this error is the last one.</li>
	 * </ul>
	 * The field {@code method} gives an error for each value that is no text. The field {@code url} or {@code contentType}
	 * gives an error for {@code null}, a list, an object and a number with too many digits. A node without the field
	 * {@code method} or {@code url} has the error of {@code null}.
	 *
	 * @param input the data of the node that are the same for each execution
	 * @return the node for each of its executions, or its errors
	 * @throws IllegalArgumentException when the node has a part that the action cannot examine, also when another field
	 *                                  is incorrect. Such a part is another node type, a reference, an escaped reference,
	 *                                  an expression, another key that starts with {@code $oc_}, a {@code request},
	 *                                  {@code path}, {@code query} or {@code header} that is no object, and a
	 *                                  {@code :name} part of the URL that does not agree with {@code request.path}. The
	 *                                  message is "The engine cannot send the field request.path of the node createCI_1."
	 *                                  with the field of the part: {@code type}, {@code url}, {@code contentType},
	 *                                  {@code request}, {@code request.path}, {@code request.query},
	 *                                  {@code request.header} or {@code request.body}. The message shows no value of the
	 *                                  node, and the exception has no cause.
	 */
	public NodePreparationResult prepare(NodeInput input) {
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
