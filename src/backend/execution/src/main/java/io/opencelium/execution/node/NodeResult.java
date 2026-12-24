package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.path.ReceivedResponse;

/** The result of 1 execution of a node. */
public sealed interface NodeResult permits NodeResult.Done, NodeResult.FailedRequest, IncorrectNode {

	/**
	 * The external system accepted the request.
	 *
	 * @param response the full response
	 */
	record Done(ReceivedResponse response) implements NodeResult {

	}

	/**
	 * A request of the node failed: an authentication step of its connector or the request of the node itself. Also, after
	 * an authentication step: the engine cannot make the next step, or a field of the node is incorrect, so the request of
	 * the node did not go out. The message holds no value, no URL, no header and no body.
	 *
	 * @param alias      the alias of the node
	 * @param round      the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for
	 *                   a node outside a LOOP
	 * @param path       the JSON Pointer of the node in the workflow
	 * @param step       the ID of the authentication step that failed or that the engine cannot make; {@code null} for the
	 *                   request of the node
	 * @param statusCode the status code of the external system; {@code null} when its status line did not come
	 * @param code       the reason
	 * @param message    the cause and the repair, for the OpenCelium user
	 * @param response   the full response; {@code null} when no full response came, and for an authentication step, whose
	 *                   response can hold a credential
	 */
	record FailedRequest(String alias, List<Integer> round, String path, String step, Integer statusCode,
			NodeErrorCode code, String message, ReceivedResponse response) implements NodeResult {

		/** Copies the rounds, so that the result does not change after its constructor. */
		public FailedRequest {
			round = List.copyOf(round);
		}

	}

}
