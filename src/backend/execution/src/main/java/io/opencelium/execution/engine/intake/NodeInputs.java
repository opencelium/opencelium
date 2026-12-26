package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.node.NodeConnector;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.SharedConnector;
import io.opencelium.execution.script.ScriptLimits;

/**
 * Gives the action of a node its data from the job message of 1 run: the limits of the run, the addresses of the secret
 * global variables, and the connector of an {@code operation} node. None of them is a secret.
 */
final class NodeInputs {

	private final JobMessage message;

	private final PathLimits pathLimits;

	private final CalculationLimits calculationLimits;

	private final ScriptLimits scriptLimits;

	/** The addresses of each secret global variable, by its name. */
	private final Map<String, Set<String>> secretVariables = new HashMap<>();

	/** The part of each connector that all its nodes share, by connector key. */
	private final Map<String, SharedConnector> connectors = new HashMap<>();

	NodeInputs(JobMessage message) {
		this.message = message;
		RunLimits limits = message.limits();
		this.pathLimits = new PathLimits(limits.maxResponseSizeMb(), limits.maxPathSeconds(), limits.maxPathMemoryMb());
		this.calculationLimits = new CalculationLimits(limits.maxExpressionMemoryMb(), limits.maxExpressionSeconds());
		this.scriptLimits = new ScriptLimits(limits.maxScriptSeconds(), limits.maxScriptMemoryMb());
		message.globalVariables().forEach((name, variable) -> {
			if (variable.secret() != null) {
				// The preparation keeps this set for each reference to the secret, and a set of Set.copyOf needs no other copy.
				secretVariables.put(name, Set.copyOf(variable.addresses()));
			}
		});
		message.connectors()
			.forEach((key, connector) -> connectors.put(key, new SharedConnector(connector.config(),
					connector.authentication(), connector.publicValues(), connector.acceptedAddresses())));
	}

	/** @return the limits of the run for each path that the engine evaluates */
	PathLimits pathLimits() {
		return pathLimits;
	}

	/** @return the limits of the run for each expression that the engine calculates */
	CalculationLimits calculationLimits() {
		return calculationLimits;
	}

	/** @return the limits of the run for each script */
	ScriptLimits scriptLimits() {
		return scriptLimits;
	}

	/**
	 * @param variable the name of a global variable
	 * @return {@code true} when the run has a secret global variable with the name
	 */
	boolean isSecret(String variable) {
		return secretVariables.containsKey(variable);
	}

	/** @param node a {@code request} node or an {@code operation} node */
	NodeInput of(WorkflowNode node) {
		return node.type() == NodeType.OPERATION
				? new NodeInput(node.alias(), node.path(), node.fields(), pathLimits, calculationLimits,
						message.limits().maxPages(), secretVariables, connectorOf(node))
				: new NodeInput(node.alias(), node.path(), node.fields(), pathLimits, calculationLimits, secretVariables);
	}

	private NodeConnector connectorOf(WorkflowNode node) {
		ConnectorData connector = message.connectors().get(node.connector());
		return new NodeConnector(connectors.get(node.connector()), message.operations().get(node.alias()),
				new RequestLimits(Duration.ofSeconds(connector.timeoutSeconds()), connector.tlsCertificateCheck(),
						RequestLimits.MAX_STEP_RESPONSE_BYTES));
	}

}
