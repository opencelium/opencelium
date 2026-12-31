package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.request.RequestLimits;

/// Only the send writes the request, and again for each try. So no plaintext of a header with a secret global variable
/// waits in the memory with the node, and no text of a list that goes out in more than 1 request.
record UnwrittenRequestNode(String alias, String path, List<Integer> round, NodeFields fields,
		FilledRequest filledRequest, RequestLimits limits, boolean hasOwnTimeLimit, @Nullable NodeRetry retry,
		RunValues values, CalculationLimits calculationLimits) implements DivisibleNode {

	UnwrittenRequestNode {
		round = List.copyOf(round);
	}

	@Override
	public UnwrittenRequestNode withBody(Object body) {
		return new UnwrittenRequestNode(alias, path, round, fields.withBody(body), filledRequest, limits,
				hasOwnTimeLimit, retry, values, calculationLimits);
	}

	/// Without the fields and the values of the run, which can hold a credential: a log line can show the text of a
	/// record.
	@Override
	public String toString() {
		return "UnwrittenRequestNode[alias=" + alias + ", path=" + path + ", round=" + round + "]";
	}

}
