package io.opencelium.execution.node;

import java.util.List;
import java.util.concurrent.CancellationException;

import org.springframework.stereotype.Component;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.execution.authentication.AuthenticationRun;
import io.opencelium.execution.authentication.ConnectorParts;
import io.opencelium.execution.authentication.LastRequest;
import io.opencelium.execution.authentication.Refusal;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.authentication.RunEnd;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.authentication.SentRequest;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.FullOutcome;
import io.opencelium.execution.request.RequestClient;

/**
 * The action of a node that sends a request. The engine prepares each node 1 time for a run, and it sends the prepared
 * node for each execution.
 */
@Component
public final class NodeAction {

	private final AuthenticationRun run;

	private final RequestClient client;

	private final EvaluationThreads evaluations;

	/**
	 * @param run         sends the authentication steps that an {@code operation} node needs
	 * @param client      sends the request of a node
	 * @param evaluations evaluate the error conditions of an operation of an invoker
	 */
	public NodeAction(AuthenticationRun run, RequestClient client, EvaluationThreads evaluations) {
		this.run = run;
		this.client = client;
		this.evaluations = evaluations;
	}

	/**
	 * Prepares a {@code request} node or an {@code operation} node. It sends nothing, and it needs no secret. The body is
	 * JSON, a form or a text. A node without the field {@code body} has no body, and a JSON body can be the JSON value
	 * {@code null}.
	 * <p>
	 * An {@code operation} node can have placeholders: <code>{name}</code> with the name of an item of its connector, in
	 * {@code url}, in {@code contentType} and in each text value of {@code path}, {@code query}, {@code header} and
	 * {@code body}, at each depth. A name without an item is a part of the text, and so is a brace in another place, for
	 * example in the name of a header or of a body field. In a {@code request} node, each brace is a part of the text. The
	 * preparation examines the address and each field without a placeholder. {@link #send} examines the other fields. A
	 * {@code contentType} or a header {@code Content-Type} with a placeholder of an item gives the format only at the send,
	 * so {@link #send} examines the format and the body then, also a body without a placeholder.
	 * <p>
	 * An incorrect field gives an error, and the result has the errors of all fields together, 100 or less:
	 * <ul>
	 * <li>{@code connector}: an authentication step that the node needs has no address, or an address that the connector
	 * does not accept. Only the first such step gives an error.</li>
	 * <li>{@code method}: a text that is no token of HTTP, and {@code CONNECT} and {@code TRACE} in each case of the
	 * letters.</li>
	 * <li>{@code url}: a URL without an address, and a URL with a username or a password. For an {@code operation} node,
	 * also an address that the connector does not accept. The public values alone give this address, so a protected or a
	 * private item in the scheme, the host or the port gives no address. A URL whose encoded path and query have more than
	 * {@value io.opencelium.execution.request.RequestLimits#MAX_CHARACTERS} characters is an error too, and the action
	 * examines no field after it.</li>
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
	 *                                  is incorrect. Such a part is another node type, an {@code operation} node without
	 *                                  a connector, an operation of the invoker with a pagination, a reference, an escaped
	 *                                  reference, an expression, another key that starts with {@code $oc_}, a
	 *                                  {@code request}, {@code path}, {@code query} or {@code header} that is no object,
	 *                                  and a {@code :name} part of the URL that does not agree with {@code request.path}.
	 *                                  In an {@code operation} node, the form of a placeholder hides a {@code :name} in
	 *                                  it, also without an item of this name. An escaped placeholder is a text, so it
	 *                                  hides none. The message is "The engine cannot send the field request.path of the
	 *                                  node createCI_1." with the field of the part:
	 *                                  {@code type}, {@code connector}, {@code operation}, {@code url},
	 *                                  {@code contentType}, {@code request}, {@code request.path}, {@code request.query},
	 *                                  {@code request.header} or {@code request.body}. The message shows no value of the
	 *                                  node, and the exception has no cause.
	 */
	public NodePreparationResult prepare(NodeInput input) {
		return NodePreparation.of(input);
	}

	/**
	 * Sends the request of the node 1 time and reads the full response.
	 * <p>
	 * For an {@code operation} node, the action first sends the authentication steps that the node needs: the ones whose
	 * step items its placeholders name, directly or through a computed item. Then it replaces each placeholder by the value
	 * of its item. An item without a value gives an empty text, and the action reads no placeholder and no {@code :name} in
	 * a value. A backslash before a placeholder gives the text of the placeholder. A text of a JSON body stays a text. A
	 * value goes into the URL as it is, and then the action encodes each character that a URL does not permit and each
	 * {@code #} of a value. It encodes the value of a path parameter and of a query parameter in full.
	 * <p>
	 * The action examines each field with a placeholder after this, and the field has the errors that {@link #prepare}
	 * describes. A value that moves the address of the URL and an item that is above a limit of the computed items are
	 * errors too. When no request went out, the result has all these errors together. After an authentication step, the
	 * first error gives a failed request.
	 * <p>
	 * An authentication step that fails ends the execution with a failed request that has its step ID. The action cannot
	 * make a step when a value gives the step an incorrect header or moves its address, or when the step names an item
	 * above a limit of the computed items. When a request went out before, such a step gives a failed request with its step
	 * ID too. When no request went out, it gives 1 error at the field {@code connector}. The errors of the other fields do
	 * not come with this error, because the action did not fill them yet.
	 * <p>
	 * The time limit and the TLS certificate check of the connector apply to each request. The response to the request of
	 * the node has the size limit of the run. The error conditions of the operation of the invoker apply to a {@code 2XX}
	 * response, with the limits of the run.
	 *
	 * @param node    the prepared node
	 * @param round   the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a
	 *                node outside a LOOP
	 * @param secrets gives the protected values of the connector of an {@code operation} node, and the proxy of each
	 *                request
	 * @return the response, the reason of the failed request, or the errors that the action found before the first request
	 * @throws CancellationException when the thread is interrupted, or the evaluations are closed, while the error
	 *                               conditions of an {@code operation} node read the response. The request of the node
	 *                               already went out and can have an effect in the external system, so the caller must
	 *                               not treat the node as not sent.
	 * @throws IllegalStateException when the external system answers with a status code that is no status code of HTTP,
	 *                               for example {@code 000}; the message shows no value
	 */
	public NodeResult send(PreparedNode node, List<Integer> round, NodeSecrets secrets) {
		return switch (node) {
			case PreparedRequestNode requestNode -> sendRequestNode(requestNode, round, secrets);
			case PreparedOperationNode operationNode -> sendOperationNode(operationNode, round, secrets);
		};
	}

	/**
	 * Sends the request of the node as {@link #send(PreparedNode, List, NodeSecrets)} does, with the kept values of the run.
	 * <p>
	 * The action sends no authentication step for a valid kept value, and it keeps the value of each step item with a
	 * lifetime for the next nodes of the run. When 2 nodes need the same value at the same time, only 1 of them sends the
	 * authentication step. The other one waits for it, but not longer than the time limit of the connector. When a request
	 * with a kept value gets the status code 401, the action ends this value, sends the authentication steps again and
	 * repeats the request 1 time.
	 *
	 * @param node    the prepared node
	 * @param round   the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a
	 *                node outside a LOOP
	 * @param kept    the kept values of the run for the connector of the node; {@code null} for a {@code request} node,
	 *                which has no connector
	 * @param secrets gives the protected values of the connector of an {@code operation} node, and the proxy of each
	 *                request
	 * @return as {@link #send(PreparedNode, List, NodeSecrets)}
	 * @throws CancellationException    in 2 cases, which the caller cannot tell apart, so it must not treat the node as not
	 *                                  sent:
	 *                                  <ul>
	 *                                  <li>The thread is interrupted, or the evaluations are closed, while the error
	 *                                  conditions of an {@code operation} node read the response. The request of the node
	 *                                  already went out and can have an effect in the external system.</li>
	 *                                  <li>The thread is interrupted while the node waits for the authentication steps of
	 *                                  another node. The request of the node did not go out, or the external system refused
	 *                                  it with the status code 401.</li>
	 *                                  </ul>
	 * @throws IllegalArgumentException when an {@code operation} node gets no kept values. The action sends no request then.
	 * @throws IllegalStateException    as {@link #send(PreparedNode, List, NodeSecrets)}
	 */
	public NodeResult send(PreparedNode node, List<Integer> round, RunKeptValues kept, NodeSecrets secrets) {
		throw new UnsupportedOperationException("The send with the kept values of a run has no implementation yet.");
	}

	private NodeResult sendRequestNode(PreparedRequestNode node, List<Integer> round, NodeSecrets secrets) {
		FullOutcome outcome = client.sendForFullResponse(node.request(), node.limits(), secrets.proxy());
		if (outcome.reason() == null) {
			return new NodeResult.Done(outcome.response());
		}
		String message = RequestMessages.ofRequestNode(node.alias(), outcome.reason(), outcome.statusCode(),
				(int) node.limits().timeout().toSeconds());
		return new NodeResult.FailedRequest(node.alias(), round, node.path(), null, outcome.statusCode(),
				NodeErrorCode.of(outcome.reason()), message, outcome.response());
	}

	private NodeResult sendOperationNode(PreparedOperationNode node, List<Integer> round, NodeSecrets secrets) {
		NodeConnector connector = node.connector();
		ConnectorParts parts = new ConnectorParts(connector.publicValues(), connector.acceptedAddresses(),
				secrets::protectedValues, connector.limits(), secrets::proxy);
		LastRequest<NodeResult> last = new OperationNodeRequest(node, round, parts, client, evaluations);
		return switch (run.run(last, connector.authentication(), connector.config(), parts, KeptValues.none())) {
			case RunEnd.Last<NodeResult>(IncorrectNode incorrect, boolean afterAnotherOne) ->
				notSent(node, round, null, incorrect, afterAnotherOne);
			case RunEnd.Last<NodeResult>(NodeResult result, _) -> result;
			case RunEnd.FailedStep<NodeResult>(SentRequest step) ->
				new NodeResult.FailedRequest(node.alias(), round, node.path(), step.stepId(), step.statusCode(),
						NodeErrorCode.of(step.reason()),
						RequestMessages.of(step, (int) connector.limits().timeout().toSeconds()), null);
			case RunEnd.Refused<NodeResult>(String stepId, Refusal reason, boolean afterAnotherOne) -> {
				// Always a step: the address of the node itself is an accepted one since the preparation.
				NodeErrors errors = new NodeErrors(node.alias(), node.path());
				errors.stepThatCannotGoOut(stepId, reason);
				yield notSent(node, round, stepId, new IncorrectNode(errors.list()), afterAnotherOne);
			}
		};
	}

	/**
	 * The result for a request that did not go out. The node itself is incorrect only when no other request went out,
	 * because a request can have an effect in the external system. After a request, the first error is the reason of the
	 * failed request.
	 *
	 * @param stepId the ID of the authentication step that did not go out; {@code null} for the request of the node
	 */
	private static NodeResult notSent(PreparedOperationNode node, List<Integer> round, String stepId,
			IncorrectNode incorrect, boolean afterAnotherOne) {
		if (!afterAnotherOne) {
			return incorrect;
		}
		NodeError first = incorrect.errors().getFirst();
		return new NodeResult.FailedRequest(node.alias(), round, node.path(), stepId, null, first.code(),
				first.message(), null);
	}

}
