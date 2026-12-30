package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.request.RequestLimits;

/**
 * Only the send asks for the headers with a secret global variable, and again for each try, so that no plaintext waits
 * in the memory with the node.
 */
record SecretRequestNode(String alias, String path, List<Integer> round, NodeFields fields, FilledRequest filledRequest,
		RequestLimits limits, boolean hasOwnTimeLimit, @Nullable NodeRetry retry, RunValues values,
		CalculationLimits calculationLimits) implements FilledNode {

	SecretRequestNode {
		round = List.copyOf(round);
	}

	/**
	 * Without the fields and the values of the run, which can hold a credential: a log line can show the text of a
	 * record.
	 */
	@Override
	public String toString() {
		return "SecretRequestNode[alias=" + alias + ", path=" + path + ", round=" + round + "]";
	}

}
