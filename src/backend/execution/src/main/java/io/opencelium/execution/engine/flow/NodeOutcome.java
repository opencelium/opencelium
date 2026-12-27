package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;

/** The result of 1 node, as far as the flow and the reports need it. It holds no value of the run. */
public sealed interface NodeOutcome {

	/**
	 * The node has its result, and the flow continues.
	 *
	 * @param statusCode the status code of the last response of the node; {@code null} for a script node
	 */
	record Done(Integer statusCode) implements NodeOutcome {

	}

	/**
	 * The node failed, and the flow starts no new node.
	 *
	 * @param statusCode the status code of the last response of the node; {@code null} for a node without a response
	 * @param errors     the errors of the node, at least 1, each with its alias
	 */
	record Failed(Integer statusCode, List<ReportedError> errors) implements NodeOutcome {

		/** Copies the list, so that the outcome does not change after its constructor. */
		public Failed {
			errors = List.copyOf(errors);
		}

	}

	/**
	 * The request of the node failed, and the OpenCelium user accepts this failure. So the node is failed, and the flow
	 * continues, except when the run already stops for another reason.
	 *
	 * @param statusCode the status code of the last response of the node; {@code null} for a node without a response
	 * @param error      the error of the request, with the alias of the node
	 */
	record FailedAndContinues(Integer statusCode, ReportedError error) implements NodeOutcome {

	}

	/**
	 * The stop of the run ended the node before its result, so the flow starts no new node.
	 *
	 * @param statusCode the status code of the last response of the node; {@code null} for a node without a response
	 */
	record Stopped(Integer statusCode) implements NodeOutcome {

	}

}
