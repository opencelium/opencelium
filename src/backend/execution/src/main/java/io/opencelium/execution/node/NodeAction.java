package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;

import org.springframework.stereotype.Component;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.execution.authentication.AuthenticationRun;
import io.opencelium.execution.authentication.ConnectorParts;
import io.opencelium.execution.authentication.PageStepValues;
import io.opencelium.execution.authentication.Refusal;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.authentication.RunEnd;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.authentication.SentRequest;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.request.FullOutcome;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.script.ScriptRunner;

/**
 * The action of a node that sends a request. The engine prepares each node 1 time for a run. For each execution, it fills
 * the prepared node with the values of the run, and it sends the filled node.
 */
@Component
public final class NodeAction {

	private final AuthenticationRun run;

	private final RequestClient client;

	private final EvaluationThreads evaluations;

	private final Calculation calculation;

	/**
	 * @param run         sends the authentication steps that an {@code operation} node needs
	 * @param client      sends the request of a node
	 * @param evaluations evaluate the error conditions and the pagination of an operation of an invoker
	 * @param calculation calculates the expressions of a node, and gives the text of a value of the run
	 */
	public NodeAction(AuthenticationRun run, RequestClient client, EvaluationThreads evaluations,
			Calculation calculation) {
		this.run = run;
		this.client = client;
		this.evaluations = evaluations;
		this.calculation = calculation;
	}

	/**
	 * Prepares a {@code request} node or an {@code operation} node. It sends nothing, and it needs no secret. The body is
	 * JSON, a form or a text. A node without the field {@code body} has no body, and a JSON body can be the JSON value
	 * {@code null}.
	 * <p>
	 * {@code url}, {@code contentType} and each text value of {@code path}, {@code query}, {@code header} and {@code body}
	 * can have references, at each depth. A value of these 4 parts can also be an expression: an object with only the key
	 * {@code $oc_expr} and a text. Such a value and the full {@code url} can also be a script: an object with only the key
	 * {@code $oc_script}, whose value has the text {@code code} and possibly the object {@code inputs}. A value in an input
	 * can have references and expressions, but no script. A name in an object is no value, so a reference in it is a part of
	 * the name. The preparation reads each reference, each expression and each script 1 time for the run, and it examines
	 * each field without one. It runs no script, and it does not examine a code. {@link #fill} examines the other fields.
	 * When only {@link #fill} can give the format of the body, it examines the format and the body, also a body with fixed
	 * values. <code>{##</code> gives the text <code>{#</code>.
	 * <p>
	 * Only a header of a {@code request} node can name a secret global variable, also in a text with other characters and in
	 * an expression. The preparation finds each reference to one, also a reference that a calculation does not read. At each
	 * other place, the value gives an error, and an input of a script is such a place, also for a script in a header. A
	 * header that the HTTP client writes itself has no effect, so its value is not examined and gives the node no reference.
	 * <p>
	 * An {@code operation} node can have placeholders: <code>{name}</code> with the name of an item of its connector, in
	 * {@code url}, in {@code contentType} and in each text value of {@code path}, {@code query}, {@code header} and
	 * {@code body}, at each depth. A name without an item is a part of the text, and so is a brace in another place, for
	 * example in the name of a header or of a body field. In a {@code request} node, each brace is a part of the text. The
	 * preparation examines the address of a URL without a reference and each field without a placeholder. {@link #send}
	 * examines the fields with a placeholder. A {@code contentType} or a header {@code Content-Type} with a placeholder of
	 * an item gives the format only at the send, so {@link #send} examines the format and the body then, also a body
	 * without a placeholder.
	 * <p>
	 * The pagination of the operation of the invoker sets 1 parameter, header or body field for each page of a list: a
	 * number, or the cursor that the page before gives. The node gives the start value there, or else the invoker. For a
	 * start value of the invoker, the preparation adds the body and each object around a body field when the node does not
	 * have them, or has {@code null} there. A list needs no start value for a cursor, and its first request then stays as
	 * the node gives it. The preparation also examines the fields with a cursor then, because the second request can have a
	 * body when the first one has none. A pagination in which each page gives the URL of the next page sets no field.
	 * <p>
	 * An incorrect field gives 1 error, and the result has the errors of all fields together, 100 or less:
	 * <ul>
	 * <li>{@code connector}: an authentication step that the node needs has no address, or an address that the connector
	 * does not accept. Only the first such step gives an error.</li>
	 * <li>{@code method}: a text that is no token of HTTP, and {@code CONNECT} and {@code TRACE} in each case of the
	 * letters.</li>
	 * <li>{@code url}: a URL without an address, and a URL with a username or a password. For an {@code operation} node,
	 * also an address that the connector does not accept. The public values alone give this address, so a protected or a
	 * private item in the scheme, the host or the port gives no address. For a {@code request} node, also an address that a
	 * secret global variable in a header does not accept. A URL whose encoded path and query have more than
	 * {@value io.opencelium.execution.request.RequestLimits#MAX_CHARACTERS} characters is an error too, and the action
	 * examines no field after it. The query of the URL cannot have the parameter that the pagination sets.</li>
	 * <li>{@code url}, {@code contentType}, a path parameter, a query parameter and a value at each depth of the body, and
	 * each header of an {@code operation} node: a reference to a secret global variable. An error in an expression has the
	 * path of the text of the expression and the position of the first such reference in this text.</li>
	 * <li>The start value of a pagination that sets a number: each value that is no whole number of 0 or more with
	 * {@value PageNumber#MAX_DIGITS} digits or less, also as a text with digits only. A value around a body field that the
	 * pagination sets: each value that is no object.</li>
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
	 * <li>A parameter, a header, a field of a form or a {@code contentType} that goes out as a header: the one with which
	 * the parameters, the headers and the form have more than
	 * {@value io.opencelium.execution.request.RequestLimits#MAX_CHARACTERS} characters together in the request. The action
	 * examines no field after it, so this error is the last one.</li>
	 * </ul>
	 * The field {@code method} gives an error for each value that is no text. The field {@code url} or {@code contentType}
	 * gives an error for {@code null}, a list, an object and a number with too many digits. A node without the field
	 * {@code method} or {@code url} has the error of {@code null}.
	 *
	 * @param input the data of the node that are the same for each execution
	 * @return the node for each of its executions, or its errors
	 * @throws IllegalArgumentException when the node has a part that the action cannot examine, also when another field
	 *                                  is incorrect. Such a part is another node type, an {@code operation} node without
	 *                                  a connector, an operation of the invoker with an incomplete pagination, a reference,
	 *                                  an expression or a script with an incorrect form, an expression as {@code url} or
	 *                                  {@code contentType}, a script as {@code contentType} or in an input of a script,
	 *                                  another key that starts with {@code $oc_}, a {@code request}, {@code path},
	 *                                  {@code query} or {@code header} that is no object, and a {@code :name} part of the
	 *                                  URL that does not agree with {@code request.path}. A script as {@code url} has no
	 *                                  such part.
	 *                                  In an {@code operation} node, the form of a placeholder hides a {@code :name} in it,
	 *                                  also without an item of this name. An escaped placeholder is a text, so it hides
	 *                                  none. The message is "The engine cannot send the field request.path of the node
	 *                                  createCI_1." with the field of the part: {@code type}, {@code connector},
	 *                                  {@code operation}, {@code url}, {@code contentType}, {@code request},
	 *                                  {@code request.path}, {@code request.query}, {@code request.header} or
	 *                                  {@code request.body}. The message shows no value of the node, and the exception has
	 *                                  no cause.
	 */
	public NodePreparationResult prepare(NodeInput input) {
		return NodePreparation.of(input);
	}

	/**
	 * Finds the errors that {@link #prepare} finds, also in a node that has a script, or a reference or an expression with an
	 * incorrect form. Such a value gives no error here and hides none: the action treats its field as one that only
	 * {@link #fill} can examine. A secret global variable in the same text keeps its error, but not in a script and not in an
	 * expression that does not follow its language. The caller finds the references and the expressions with
	 * {@link PlacedText}, and each script with {@link PlacedScript}, for each node type in the same way.
	 *
	 * @param input the data of the node that are the same for each execution
	 * @return the errors of all fields together, as {@link #prepare} describes them; empty for none
	 * @throws IllegalArgumentException when the node has another part that the action cannot examine, as {@link #prepare}
	 *                                  describes it
	 */
	public List<NodeError> errorsOf(NodeInput input) {
		return switch (prepare(ReadableNode.of(input))) {
			case IncorrectNode incorrect -> incorrect.errors();
			case PreparedNode _ -> List.of();
		};
	}

	/**
	 * Fills the references, the expressions and the scripts of a prepared node with the values of 1 execution, and examines
	 * each field that has one. It also examines the address of the URL. It sends nothing, and it asks for no secret: a header
	 * with a secret global variable stays open until {@link #send}, with all its references. A value is only data, so the
	 * action reads no reference, no placeholder and no {@code :name} in it.
	 * <p>
	 * A value of a JSON body that is only 1 reference, 1 expression or 1 script keeps its JSON type, also {@code null}. In
	 * each other field, the value must be one that {@link #prepare} accepts there. A query parameter, a header or a field of a
	 * form with the value {@code null} does not go out. A list gives 1 query parameter or 1 field of a form for each element.
	 * For {@code null} as the start value of a list, the node gets the start value of the invoker. A reference in a text
	 * with other characters gives the text of its value, and it gives an empty text for {@code null}. A reference must
	 * permit a missing value with a question mark at its end. Without it, a missing value is an error, and so is
	 * {@code null} in each place except a full value of a JSON body.
	 * <p>
	 * A script can give the full URL of the node, a path parameter, a query parameter, a header, the full body, or a value at
	 * each depth of the body. Each script runs 1 time in this call. {@link #send} uses the same result for each page and for
	 * a repeated request, and the filled request has the result at the place of the script. An input keeps the JSON type of
	 * its value, and a placeholder in it is only text. A script does not start when an input is incorrect, or after another
	 * script of the node or its result above a limit. The value of a result has the limits of a calculation, and above
	 * them the script has the error.
	 * <p>
	 * A field gets 1 error or none, as {@link #prepare} describes it, also when 2 of its references have no value. Only a
	 * field with a script can have more: 1 for each incorrect input, with its full place. A script without a value gives 1
	 * error at the script, whose path ends with {@code /$oc_script}. An error in an expression has the path of the text of the
	 * expression and the position in this text. The names in a form body that is only 1 reference, 1 expression or 1 script
	 * are values too, so an error of its field has the path of the body.
	 *
	 * @param node    the prepared node, which does not change
	 * @param round   the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a
	 *                node outside a LOOP
	 * @param values  the values that the node and the inputs of its scripts read in these rounds. The filled node keeps this
	 *                object for a header with a secret global variable, so the reads of the node end only after {@link #send}.
	 * @param scripts runs the scripts of the run; empty when the engine has no script engine, and the node then has no
	 *                script
	 * @return the node for its send, or the errors of all its fields together, 100 or less, each with the round
	 * @throws CancellationException when an interrupt of the thread ends a calculation of the node, and when a script of the
	 *                               node does not start because of the stop of the run. The script runner lets an open script
	 *                               come to its end. A node with a script that ended with an error gives this error, and not
	 *                               the exception.
	 * @throws IllegalStateException when a value has the secret mark, but the preparation did not know its global variable as
	 *                               a secret one, and for a node with a script when there is no script runner. This is an
	 *                               error of the engine, and the message shows no value.
	 */
	public NodeFillResult fill(PreparedNode node, List<Integer> round, RunValues values, Optional<ScriptRunner> scripts) {
		return NodeFill.of(node, round, values, calculation, scripts);
	}

	/**
	 * Sends the request of the node and reads the full response. The request goes out 1 time, or 2 times when the external
	 * system refuses a kept value.
	 * <p>
	 * A header with a secret global variable gets its value directly before the request, and the action keeps no plaintext
	 * after the request. The header then has the errors that {@link #fill} describes, with the round of the node. When it is
	 * the header {@code Content-Type}, it gives the format of the body, so the action also examines the body then. With an
	 * error, the action sends no request. The filled request in the result has a mark in place of all headers of the node.
	 * <p>
	 * An operation of the invoker with a pagination gives a list in pages. The action then sends 1 request for each page, 1
	 * after the other, and it gives 1 response with the array elements of all pages. All pages use the values of the same
	 * authentication steps, also a value without a lifetime. The steps go out again when a lifetime ends, and when a page
	 * gets the status code 401 for a value from before this page. The action then repeats this page 1 time, and the repeat
	 * does not count as a page. A page that fails ends the list, and the result has the response of this page. A list with
	 * more pages than the limit of the run gives a failed request with the response of the last page that the action read,
	 * and the action sends no request for the next page.
	 * <p>
	 * A cursor and the URL of the next page are values of the external system, so the action reads no placeholder in them.
	 * A cursor goes into its field as a full value of this field. The URL of the next page replaces the URL and the query
	 * parameters of the node, and the method, the headers and the body stay. A value that a request of the list already
	 * used, and a URL that does not have the address of the first request, give a failed request with the response of the
	 * page that gave the value. A cursor that its field does not accept, and a cursor or a URL that is too long, give a
	 * failed request without a response. In each of these cases, the action sends no request for the next page.
	 * <p>
	 * For an {@code operation} node, the action first sends the authentication steps that the node needs: the ones whose
	 * step items its placeholders name, directly or through a computed item. Then it replaces each placeholder by the value
	 * of its item. An item without a value gives an empty text, and the action reads no placeholder and no {@code :name} in
	 * a value. A backslash before a placeholder gives the text of the placeholder. A text of a JSON body stays a text. A
	 * value goes into the URL as it is, and then the action encodes each character that a URL does not permit and each
	 * {@code #} of a value. It encodes the value of a path parameter and of a query parameter in full.
	 * <p>
	 * The action examines each field with a placeholder after this, and the field has the errors that {@link #prepare}
	 * describes, with the round of the node. A value that moves the address of the URL and an item that is above a limit of
	 * the computed items are errors too. When no request went out, the result has all these errors together. After an
	 * authentication step and after a page, the first error gives a failed request.
	 * <p>
	 * An authentication step that fails ends the execution with a failed request that has its step ID. The action cannot
	 * make a step when a value gives the step an incorrect header or moves its address, or when the step names an item
	 * above a limit of the computed items. When a request went out before, such a step gives a failed request with its step
	 * ID too. When no request went out, it gives 1 error at the field {@code connector}. The errors of the other fields do
	 * not come with this error, because the action did not fill them yet.
	 * <p>
	 * The action sends no authentication step for a valid kept value, and it keeps the value of each step item with a
	 * lifetime for the next nodes of the run. When 2 nodes need the same value at the same time, only 1 of them sends the
	 * authentication step. The other one waits for it, but not longer than the time limit of the connector. When a request
	 * with a kept value gets the status code 401, the action ends this value, sends the authentication steps again and
	 * repeats the request 1 time. When the request of the node cannot go out, for example because of an incorrect field,
	 * the action also ends the kept values that the node used.
	 * <p>
	 * The time limit and the TLS certificate check of the connector apply to each request. The response to the request of
	 * the node has the size limit of the run, and the bodies of all pages together have it too. The error conditions of the
	 * operation of the invoker apply to a {@code 2XX} response, with the limits of the run.
	 * <p>
	 * After the stop of the run, the action sends no new request: not the first one, no request after an authentication step,
	 * no repeat, and no request for the next page of a list. The stop also ends a calculation of the node and its wait for
	 * memory. A request that is open at the stop comes to its end. When the node has no other request after it, the node gets
	 * its usual result.
	 *
	 * @param node    the node with the values of this execution
	 * @param kept    the kept values of the run for the connector of the node; {@code null} for a {@code request} node,
	 *                which has no connector
	 * @param secrets gives the protected values of the connector of an {@code operation} node, and the proxy of each
	 *                request
	 * @param stop    the stop of the run of the node
	 * @return the response or the reason of the failed request, each with the filled request of the node, or the errors
	 *         that the action found before the first request, each with the round of the node; {@link NodeResult.Stopped}
	 *         only when the stop kept a request from going out
	 * @throws CancellationException    in 3 cases, but never because of the stop. The caller cannot tell the cases apart, so
	 *                                  it must not treat the node as not sent:
	 *                                  <ul>
	 *                                  <li>The thread is interrupted while a header with a secret global variable gets its
	 *                                  value. The request of the node did not go out.</li>
	 *                                  <li>The thread is interrupted, or the evaluations are closed, while the error
	 *                                  conditions or the pagination of an {@code operation} node read the response. The
	 *                                  request of the node already went out and can have an effect in the external
	 *                                  system.</li>
	 *                                  <li>The thread is interrupted before or while the node waits for its turn to send the
	 *                                  authentication steps. The request of the node did not go out, or the external system
	 *                                  refused it with the status code 401. The requests for the pages before went out.</li>
	 *                                  </ul>
	 * @throws IllegalArgumentException when an {@code operation} node gets no kept values. The action sends no request then.
	 * @throws IllegalStateException    when the external system answers with a status code that is no status code of HTTP,
	 *                                  for example {@code 000}. Also when the run cannot read a secret global variable, and
	 *                                  when the preparation did not know that a global variable of a header with a secret is
	 *                                  secret too; the request did not go out then. The message shows no value.
	 */
	public NodeResult send(FilledNode node, RunKeptValues kept, NodeSecrets secrets, RunStop stop) {
		return switch (node) {
			case FilledRequestNode requestNode -> sendRequestNode(requestNode, secrets, stop);
			case SecretRequestNode secretNode -> sendSecretNode(secretNode, kept, secrets, stop);
			case FilledOperationNode operationNode -> sendOperationNode(operationNode, kept, secrets, stop);
		};
	}

	private NodeResult sendSecretNode(SecretRequestNode node, RunKeptValues kept, NodeSecrets secrets, RunStop stop) {
		Optional<NodeFillResult> filled = stop
			.resultBeforeTheStop(() -> NodeFill.withTheSecrets(node, calculation));
		if (filled.isEmpty()) {
			return new NodeResult.Stopped(null);
		}
		return switch (filled.get()) {
			case FilledNode complete -> send(complete, kept, secrets, stop);
			case IncorrectNode incorrect -> incorrect;
		};
	}

	private NodeResult sendRequestNode(FilledRequestNode node, NodeSecrets secrets, RunStop stop) {
		if (stop.isSet()) {
			return new NodeResult.Stopped(null);
		}
		FullOutcome outcome = client.sendForFullResponse(node.request(), node.limits(), secrets.proxy());
		if (outcome.reason() == null) {
			return new NodeResult.Done(outcome.response(), node.filledRequest());
		}
		String message = RequestMessages.ofRequestNode(node.alias(), outcome.reason(), outcome.statusCode(),
				(int) node.limits().timeout().toSeconds());
		return new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), null, outcome.statusCode(),
				NodeErrorCode.of(outcome.reason()), message, outcome.response(), node.filledRequest());
	}

	private NodeResult sendOperationNode(FilledOperationNode node, RunKeptValues kept, NodeSecrets secrets,
			RunStop stop) {
		if (kept == null) {
			throw new IllegalArgumentException("The operation node " + node.alias() + " has no kept values of the run.");
		}
		NodeConnector connector = node.connector();
		ConnectorParts parts = new ConnectorParts(connector.shared(), secrets::protectedValues, connector.limits(),
				secrets::proxy);
		OperationNodeRequest request = new OperationNodeRequest(node, parts, client, evaluations);
		KeptValues ofTheExecution = kept.forExecution(connector.limits().timeout());
		PageStepValues ofThePages = new PageStepValues();
		// Without a pagination, the first request gives the result.
		for (int page = 1;; page++) {
			RequestEnd end = endOf(run.run(request, parts, ofTheExecution, ofThePages, stop), request, node, page > 1);
			switch (end) {
				case RequestEnd.Ended(NodeResult.FailedRequest failed) -> {
					return failed.withTheEarlierRequests(request.lastStatusCode(), page > 1);
				}
				case RequestEnd.Ended(NodeResult result) -> {
					return result;
				}
				case RequestEnd.NextPage(ReceivedResponse last) -> {
					if (page >= node.maxPages()) {
						return new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), null, last.statusCode(),
								NodeErrorCode.TOO_MANY_PAGES, RequestMessages.ofTooManyPages(node.alias(), node.maxPages()),
								last, node.filledRequest(), last.statusCode(), true);
					}
				}
			}
		}
	}

	/**
	 * @param request    the request of the node, which knows the status code of its last response
	 * @param afterAPage {@code true} when the node read a page before this run of the authentication steps
	 */
	private static RequestEnd endOf(RunEnd<RequestEnd> end, OperationNodeRequest request, FilledOperationNode node,
			boolean afterAPage) {
		return switch (end) {
			case RunEnd.Last<RequestEnd>(RequestEnd.Ended(IncorrectNode incorrect), boolean afterAnotherOne) ->
				new RequestEnd.Ended(notSent(node, null, incorrect, afterAPage || afterAnotherOne));
			case RunEnd.Last<RequestEnd>(RequestEnd ofTheRequest, _) -> ofTheRequest;
			case RunEnd.FailedStep<RequestEnd>(SentRequest step) ->
				new RequestEnd.Ended(new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), step.stepId(),
						step.statusCode(), NodeErrorCode.of(step.reason()),
						RequestMessages.ofStepOfANode(step, (int) node.connector().limits().timeout().toSeconds()), null,
						node.filledRequest()));
			case RunEnd.Refused<RequestEnd>(String stepId, Refusal reason, boolean afterAnotherOne) -> {
				// Always a step: the address of the node itself is an accepted one since the fill.
				NodeErrors errors = new NodeErrors(node.alias(), node.path(), node.round());
				errors.stepThatCannotGoOut(stepId, reason);
				yield new RequestEnd.Ended(notSent(node, stepId, new IncorrectNode(errors.list()),
						afterAPage || afterAnotherOne));
			}
			case RunEnd.Stopped<RequestEnd> _ ->
				new RequestEnd.Ended(new NodeResult.Stopped(request.lastStatusCode()));
		};
	}

	/**
	 * The result for a request that did not go out. The node itself is incorrect only when no other request went out,
	 * because a request can have an effect in the external system. After a request, the first error is the reason of the
	 * failed request.
	 *
	 * @param stepId the ID of the authentication step that did not go out; {@code null} for the request of the node
	 */
	private static NodeResult notSent(FilledOperationNode node, String stepId, IncorrectNode incorrect,
			boolean afterAnotherOne) {
		if (!afterAnotherOne) {
			return incorrect;
		}
		NodeError first = incorrect.errors().getFirst();
		return new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), stepId, null, first.code(),
				first.message(), null, node.filledRequest());
	}

}
