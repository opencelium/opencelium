package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.request.RequestLimits;

/**
 * A {@code request} node with the values of 1 execution, except the headers with a secret global variable. Only the send
 * asks for them, so no plaintext of a secret is in this object while the node waits for its send.
 *
 * @param alias             the alias of the node
 * @param path              the JSON Pointer of the node in the workflow
 * @param round             the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty
 *                          for a node outside a LOOP
 * @param fields            the fields with the values of this execution. A header with a secret is still an
 *                          {@link OpenValue}, and the URL has an address of each secret.
 * @param filledRequest     the field {@code request} of the node with its values, for the execution data. It has a mark in
 *                          place of the headers.
 * @param limits            the limits of the request
 * @param values            gives the send the value of each reference in these headers
 * @param calculationLimits the limits of each of these values
 */
record SecretRequestNode(String alias, String path, List<Integer> round, NodeFields fields, FilledRequest filledRequest,
		RequestLimits limits, RunValues values, CalculationLimits calculationLimits) implements FilledNode {

	/** Copies the rounds, so that the node does not change after its constructor. */
	SecretRequestNode {
		round = List.copyOf(round);
	}

	/** Without a field of the node and the values of the run: they can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "SecretRequestNode[alias=" + alias + ", path=" + path + ", round=" + round + "]";
	}

}
