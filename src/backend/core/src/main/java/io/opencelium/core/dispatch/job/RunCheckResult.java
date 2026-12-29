package io.opencelium.core.dispatch.job;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.proxy.ProxyForRun;
import io.opencelium.core.variables.runs.RunGlobalVariable;

record RunCheckResult(List<RunError> errors, Map<String, RunConnector.Usable> connectors,
		Map<String, RunGlobalVariable.Usable> globalVariables, ProxyForRun globalProxy) {

	RunCheckResult {
		errors = List.copyOf(errors);
		connectors = Collections.unmodifiableMap(new HashMap<>(connectors));
		// Not Map.copyOf: a person can choose many names with 1 hash code, and only a HashMap stays fast then.
		globalVariables = Collections.unmodifiableMap(new HashMap<>(globalVariables));
	}

	static RunCheckResult failed(List<RunError> errors) {
		return new RunCheckResult(errors, Map.of(), Map.of(), null);
	}

}
