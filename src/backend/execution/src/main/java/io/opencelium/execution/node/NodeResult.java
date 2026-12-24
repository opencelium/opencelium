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
	 * The request failed. The message holds no URL, no header and no body.
	 *
	 * @param alias      the alias of the node
	 * @param round      the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for
	 *                   a node outside a LOOP
	 * @param path       the JSON Pointer of the node in the workflow
	 * @param statusCode the status code of the external system; {@code null} when its status line did not come
	 * @param code       the reason
	 * @param message    the cause and the repair, for the OpenCelium user
	 * @param response   the full response; {@code null} when no full response came
	 */
	record FailedRequest(String alias, List<Integer> round, String path, Integer statusCode, NodeErrorCode code,
			String message, ReceivedResponse response) implements NodeResult {

		/** Copies the rounds, so that the result does not change after its constructor. */
		public FailedRequest {
			round = List.copyOf(round);
		}

	}

}
