package io.opencelium.core.dispatch.job;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.proxy.ProxyForRun;
import io.opencelium.core.variables.runs.RunGlobalVariable;

/**
 * The result of the checks before a run: the errors, or the data of the resources that the nodes use.
 *
 * @param errors          the reasons why the workflow cannot run now; empty when it can
 * @param connectors      each connector that a node uses, by connector key; empty with an error
 * @param globalVariables each global variable that a node names, by its name; empty with an error
 * @param globalProxy     the global proxy for the raw request nodes; {@code null} with an error, for a workflow without a
 *                        raw request node, and for a tenant without a global proxy
 */
public record RunCheckResult(List<RunError> errors, Map<String, RunConnector.Usable> connectors,
		Map<String, RunGlobalVariable.Usable> globalVariables, ProxyForRun globalProxy) {

	/** The copies of the maps stay fast when many names have 1 hash code. */
	public RunCheckResult {
		errors = List.copyOf(errors);
		connectors = Collections.unmodifiableMap(new HashMap<>(connectors));
		globalVariables = Collections.unmodifiableMap(new HashMap<>(globalVariables));
	}

	static RunCheckResult failed(List<RunError> errors) {
		return new RunCheckResult(errors, Map.of(), Map.of(), null);
	}

}
