package io.opencelium.execution.engine.intake;

import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.engine.limits.CountedRequest;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.secrets.RunKey;

final class RunConnectors {

	private final JobMessageSecrets secrets;

	/** By connector key. The map must not change after the constructor, because parallel nodes read it. */
	private final Map<String, RunKeptValues> keptValues = new HashMap<>();

	RunConnectors(JobMessage message, RunKey key, InstantSource clock) {
		this.secrets = new JobMessageSecrets(message, key);
		message.connectors().keySet().forEach(connector -> keptValues.put(connector, new RunKeptValues(clock)));
	}

	RunConnectors(JobMessage message, RunKey key, InstantSource clock, ConnectorCounts counts) {
		throw new UnsupportedOperationException();
	}

	NodeSecrets secretsOf(String connector) {
		return secrets.ofConnector(connector);
	}

	RunKeptValues keptValuesOf(String connector) {
		return keptValues.get(connector);
	}

	CountedRequest nextRequestOf(String connector) {
		throw new UnsupportedOperationException();
	}

}
