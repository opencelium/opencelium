package io.opencelium.execution.node;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.RequestAddress;

record FilledOperationNode(String alias, String path, List<Integer> round, NodeFields fields, Set<String> itemNames,
		RequestAddress address, FilledRequest filledRequest, NodeConnector connector, PathLimits limits,
		int maxPages, @Nullable Duration timeLimit, @Nullable NodeRetry retry) implements DivisibleNode {

	FilledOperationNode {
		round = List.copyOf(round);
		// Not Set.copyOf: the message of a failed request names the items in this order.
		itemNames = Collections.unmodifiableSet(new LinkedHashSet<>(itemNames));
	}

	@Override
	public FilledOperationNode withBody(Object body) {
		return new FilledOperationNode(alias, path, round, fields.withBody(body), itemNames, address, filledRequest,
				connector, limits, maxPages, timeLimit, retry);
	}

	/** Without the fields and the connector, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "FilledOperationNode[alias=" + alias + ", path=" + path + ", round=" + round + "]";
	}

}
