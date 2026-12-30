package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

record FilledRequestNode(String alias, String path, List<Integer> round, PreparedRequest request,
		FilledRequest filledRequest, RequestLimits limits, boolean hasOwnTimeLimit, @Nullable NodeRetry retry)
		implements FilledNode {

	FilledRequestNode {
		round = List.copyOf(round);
	}

	/** Without the request, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "FilledRequestNode[alias=" + alias + ", path=" + path + ", round=" + round + "]";
	}

}
