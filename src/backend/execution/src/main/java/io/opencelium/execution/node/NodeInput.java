package io.opencelium.execution.node;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.SourceLists;

public record NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits,
		CalculationLimits calculationLimits, int maxPages, Map<String, Set<String>> secretVariables,
		@Nullable NodeConnector connector, @Nullable Duration timeLimit, @Nullable NodeRetry retry,
		@Nullable NodeSplit split, @Nullable SourceLists sourceLists) {

	public NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits,
			CalculationLimits calculationLimits, int maxPages, Map<String, Set<String>> secretVariables,
			@Nullable NodeConnector connector, @Nullable Duration timeLimit, @Nullable NodeRetry retry,
			@Nullable NodeSplit split) {
		this(alias, path, node, limits, calculationLimits, maxPages, secretVariables, connector, timeLimit, retry, split,
				null);
	}

	public NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits,
			CalculationLimits calculationLimits, int maxPages, Map<String, Set<String>> secretVariables,
			@Nullable NodeConnector connector, @Nullable Duration timeLimit) {
		this(alias, path, node, limits, calculationLimits, maxPages, secretVariables, connector, timeLimit, null, null);
	}

	public NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits,
			CalculationLimits calculationLimits, Map<String, Set<String>> secretVariables) {
		this(alias, path, node, limits, calculationLimits, 1, secretVariables, null, null);
	}

	/** Without the node and the connector, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "NodeInput[alias=" + alias + ", path=" + path + ", limits=" + limits + ", maxPages=" + maxPages + "]";
	}

}
