package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;

import io.opencelium.execution.path.ReceivedResponse;

/** The result of 1 execution of a node. */
public sealed interface NodeResult permits NodeResult.Done, NodeResult.FailedRequest, NodeResult.Stopped,
		IncorrectNode {

	/**
	 * The external system accepted the request.
	 *
	 * @param response      the full response
	 * @param filledRequest the field {@code request} of the node with its values, for the execution data
	 */
	record Done(ReceivedResponse response, FilledRequest filledRequest) implements NodeResult {

	}

	/**
	 * A request of the node failed: an authentication step of its connector or the request of the node itself. Also, after
	 * an authentication step: the engine cannot make the next step, or a field of the node is incorrect, so the request of
	 * the node did not go out. The message holds no value of the connector, of the workflow or of a response, no URL, no
	 * header and no body. It can name the path of an error condition with its filter, and a filter can have a value.
	 *
	 * @param alias          the alias of the node
	 * @param round          the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty
	 *                       for a node outside a LOOP
	 * @param path           the JSON Pointer of the node in the workflow
	 * @param step           the ID of the authentication step that failed or that the engine cannot make; {@code null} for
	 *                       the request of the node
	 * @param statusCode     the status code of the response to the failed request; {@code null} when its status line did not
	 *                       come, and for a request that did not go out
	 * @param code           the reason
	 * @param message        the cause and the repair, for the OpenCelium user
	 * @param response       the full response; {@code null} when no full response came. Also {@code null} for an authentication
	 *                       step and for an error response that a proxy with proxy credentials can have written, because
	 *                       such a response can hold a credential
	 * @param filledRequest  the field {@code request} of the node with its values, for the execution data
	 * @param lastStatusCode the status code of the last response to a request of the node itself, also of an earlier one, for
	 *                       example for the page of a list before the failed request; {@code null} for a node without a
	 *                       response of its own. The response to an authentication step does not count.
	 * @param afterAPage     {@code true} when the node read a page of a list before the failed request
	 */
	record FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
			NodeErrorCode code, String message, ReceivedResponse response, FilledRequest filledRequest,
			Integer lastStatusCode, boolean afterAPage) implements NodeResult {

		/** Copies the rounds, so that the result does not change after its constructor. */
		public FailedRequest {
			round = List.copyOf(round);
		}

		/** A failed request of a node without an earlier response of its own. The parameters are the ones of the record. */
		public FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
				NodeErrorCode code, String message, ReceivedResponse response, FilledRequest filledRequest) {
			this(alias, round, path, step, statusCode, code, message, response, filledRequest,
					step == null ? statusCode : null, false);
		}

		/**
		 * @param ofTheNode the status code of the last response of the node
		 * @param aPageCame {@code true} when the node read a page of a list before the failed request
		 * @return the same result with what the node got before the failed request
		 */
		FailedRequest withTheEarlierRequests(Integer ofTheNode, boolean aPageCame) {
			return new FailedRequest(alias, round, path, step, statusCode, code, message, response, filledRequest, ofTheNode,
					aPageCame);
		}

		/**
		 * Gives the response that a later node of the run can read. Only a response that itself shows the failure is one: a
		 * status code outside {@code 2XX}, or an error condition that applies. With each other reason, the response can look
		 * like a correct one, for example the last page before the limit of the pages. A response to a later page of a list
		 * is none either, because a later node could take a part of the list for the full list.
		 *
		 * @return the full response; empty when no later node can read it, and when no full response came
		 */
		public Optional<ReceivedResponse> readableResponse() {
			boolean showsTheFailure = code == NodeErrorCode.STATUS_CODE || code == NodeErrorCode.ERROR_CONDITION;
			return showsTheFailure && !afterAPage ? Optional.ofNullable(response) : Optional.empty();
		}

		/** Without the message and the response: a log line shows a record, and the message can name a value of a filter. */
		@Override
		public String toString() {
			return "FailedRequest[alias=" + alias + ", round=" + round + ", path=" + path + ", step=" + step
					+ ", statusCode=" + statusCode + ", code=" + code + ", lastStatusCode=" + lastStatusCode
					+ ", afterAPage=" + afterAPage + "]";
		}

	}

	/**
	 * The run stopped, and the node had 1 more request to send, which did not go out: its first one, the one after an
	 * authentication step, the one for the next page of a list, or the repeat after the status code 401 for a kept value.
	 *
	 * @param statusCode the status code of the last response to a request of the node itself, for a list the one of the last
	 *                   page; {@code null} for a node without a response of its own. The response to an authentication step
	 *                   does not count.
	 */
	record Stopped(Integer statusCode) implements NodeResult {

	}

}
