package io.opencelium.core.dispatch;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.monitoring.RunError;

/**
 * The result of the checks before a run.
 *
 * @param errors     the reasons why the workflow cannot run now; empty when it can
 * @param connectors each connector that a node uses, by connector key. With an error, it can have fewer connectors.
 */
record RunCheckResult(List<RunError> errors, Map<String, RunConnector.Usable> connectors) {

	RunCheckResult {
		errors = List.copyOf(errors);
		connectors = Collections.unmodifiableMap(new HashMap<>(connectors));
	}

}
