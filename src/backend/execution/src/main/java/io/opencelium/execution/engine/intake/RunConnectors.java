package io.opencelium.execution.engine.intake;

import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.engine.limits.CountedRequest;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.secrets.RunKey;

final class RunConnectors {

	private final JobMessageSecrets secrets;

	private final TenantId tenant;

	private final Map<String, ConnectorData> connectors;

	private final ConnectorCounts counts;

	/** By connector key. The map must not change after the constructor, because parallel nodes read it. */
	private final Map<String, RunKeptValues> keptValues = new HashMap<>();

	RunConnectors(JobMessage message, RunKey key, InstantSource clock, ConnectorCounts counts) {
		this.secrets = new JobMessageSecrets(message, key);
		this.tenant = message.tenant();
		this.connectors = message.connectors();
		this.counts = counts;
		connectors.keySet().forEach(connector -> keptValues.put(connector, new RunKeptValues(clock)));
		counts.removeTheOldCounts();
	}

	NodeSecrets secretsOf(String connector) {
		return secrets.ofConnector(connector);
	}

	RunKeptValues keptValuesOf(String connector) {
		return keptValues.get(connector);
	}

	/** A new request of the connector, with the limits of this run. */
	CountedRequest nextRequestOf(String connector) {
		return counts.of(tenant, connector).nextRequest(connectors.get(connector).limits());
	}

}
