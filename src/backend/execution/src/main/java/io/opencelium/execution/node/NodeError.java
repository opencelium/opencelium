package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.MissingReason;

/**
 * 1 incorrect field of a node.
 *
 * @param alias    the alias of the node
 * @param round    the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a
 *                 node outside a LOOP, and for an error of the preparation
 * @param path     the JSON Pointer of the field in the workflow, for example
 *                 {@code /draft/nodes/createCI_1/request/header/X-Team}
 * @param code     the kind of the error
 * @param reason   why the run has no value; {@code null} for each other code than {@link NodeErrorCode#MISSING_VALUE}
 * @param position the index of the first character of the part with the error in the text of the expression;
 *                 {@code null} for a field whose error is not in an expression
 * @param message  the cause and the repair, for the OpenCelium user; it shows no value of the node or of the run
 */
public record NodeError(String alias, List<Integer> round, String path, NodeErrorCode code, MissingReason reason,
		Integer position, String message) {

	/** Copies the rounds, so that the error does not change after its constructor. */
	public NodeError {
		round = List.copyOf(round);
	}

	/** An error without a round, a reason and a position. The parameters are the ones of the record. */
	public NodeError(String alias, String path, NodeErrorCode code, String message) {
		this(alias, List.of(), path, code, null, null, message);
	}

}
