package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

record FilledRequestNode(String alias, String path, List<Integer> round, PreparedRequest request,
		FilledRequest filledRequest, RequestLimits limits, boolean hasOwnTimeLimit) implements FilledNode {

	FilledRequestNode {
		round = List.copyOf(round);
	}

	/** Without the request, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "FilledRequestNode[alias=" + alias + ", path=" + path + ", round=" + round + "]";
	}

}
