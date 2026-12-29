package io.opencelium.execution.node;

import java.util.Map;
import java.util.Set;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.PathLimits;

public record NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits,
		CalculationLimits calculationLimits, int maxPages, Map<String, Set<String>> secretVariables,
		NodeConnector connector) {

	public NodeInput(String alias, String path, Map<String, ?> node, PathLimits limits,
			CalculationLimits calculationLimits, Map<String, Set<String>> secretVariables) {
		this(alias, path, node, limits, calculationLimits, 1, secretVariables, null);
	}

	/** Without the node and the connector, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "NodeInput[alias=" + alias + ", path=" + path + ", limits=" + limits + ", maxPages=" + maxPages + "]";
	}

}
