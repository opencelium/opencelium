package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.path.ReceivedResponse;

/** The result of 1 execution of a node. */
public sealed interface NodeResult permits NodeResult.Done, NodeResult.FailedRequest, IncorrectNode {

	/**
	 * The external system accepted the request.
	 *
	 * @param response      the full response
	 * @param filledRequest the field {@code request} of the node with its values, for the execution data; {@code null}
	 *                      for a node that the engine sent without a fill
	 */
	record Done(ReceivedResponse response, FilledRequest filledRequest) implements NodeResult {

		/** The result of a node that the engine sent without a fill. */
		public Done(ReceivedResponse response) {
			this(response, null);
		}

	}

	/**
	 * A request of the node failed: an authentication step of its connector or the request of the node itself. Also, after
	 * an authentication step: the engine cannot make the next step, or a field of the node is incorrect, so the request of
	 * the node did not go out. The message holds no value of the connector, of the workflow or of a response, no URL, no
	 * header and no body. It can name the path of an error condition with its filter, and a filter can have a value.
	 *
	 * @param alias         the alias of the node
	 * @param round         the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty
	 *                      for a node outside a LOOP
	 * @param path          the JSON Pointer of the node in the workflow
	 * @param step          the ID of the authentication step that failed or that the engine cannot make; {@code null} for
	 *                      the request of the node
	 * @param statusCode    the status code of the external system; {@code null} when its status line did not come
	 * @param code          the reason
	 * @param message       the cause and the repair, for the OpenCelium user
	 * @param response      the full response; {@code null} when no full response came, and for an authentication step,
	 *                      whose response can hold a credential
	 * @param filledRequest the field {@code request} of the node with its values, for the execution data; {@code null}
	 *                      for a node that the engine sent without a fill
	 */
	record FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
			NodeErrorCode code, String message, ReceivedResponse response,
			FilledRequest filledRequest) implements NodeResult {

		/** Copies the rounds, so that the result does not change after its constructor. */
		public FailedRequest {
			round = List.copyOf(round);
		}

		/** The result of a node that the engine sent without a fill. */
		public FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
				NodeErrorCode code, String message, ReceivedResponse response) {
			this(alias, round, path, step, statusCode, code, message, response, null);
		}

		/** Without the message and the response: a log line shows a record, and the message can name a value of a filter. */
		@Override
		public String toString() {
			return "FailedRequest[alias=" + alias + ", round=" + round + ", path=" + path + ", step=" + step
					+ ", statusCode=" + statusCode + ", code=" + code + "]";
		}

	}

}
