package io.opencelium.execution.engine.intake;

import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.secrets.RunKey;

/**
 * Gives the {@code operation} nodes of 1 run what a send needs from their connectors and what no prepared node holds: the
 * secrets of the job message, and the values that the authentication steps of the run keep. The object belongs to 1 run,
 * so its values end with the run.
 */
final class RunConnectors {

	private final JobMessageSecrets secrets;

	/** By connector key. The map does not change after the constructor, so parallel nodes can read it. */
	private final Map<String, RunKeptValues> keptValues = new HashMap<>();

	/**
	 * @param message the data of the run
	 * @param key     the key of the run, which the caller closes at the end of the run
	 * @param clock   gives the time for the lifetime of a kept value
	 */
	RunConnectors(JobMessage message, RunKey key, InstantSource clock) {
		this.secrets = new JobMessageSecrets(message, key);
		message.connectors().keySet().forEach(connector -> keptValues.put(connector, new RunKeptValues(clock)));
	}

	/**
	 * The object decrypts a secret at each call of its operations and keeps no plaintext.
	 *
	 * @param connector the connector key of an {@code operation} node of the run
	 * @return the protected values of the connector, and its effective proxy with the proxy password
	 */
	NodeSecrets secretsOf(String connector) {
		return secrets.ofConnector(connector);
	}

	/**
	 * @param connector the connector key of an {@code operation} node of the run
	 * @return the kept values that all nodes with this connector share in the run. Another connector has its own ones, also
	 *         when it has the same invoker.
	 */
	RunKeptValues keptValuesOf(String connector) {
		return keptValues.get(connector);
	}

}
