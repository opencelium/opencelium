package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.execution.node.NodeConnector;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.SourceLists;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.SharedConnector;

final class NodeInputs {

	private final JobMessage message;

	private final PathLimits pathLimits;

	private final CalculationLimits calculationLimits;

	private final Map<String, Set<String>> secretVariables = new HashMap<>();

	private final Map<String, SharedConnector> connectors = new HashMap<>();

	private final SourceLists sourceLists;

	NodeInputs(JobMessage message) {
		this.message = message;
		this.sourceLists = SourceLists.of(message.order());
		RunLimits limits = message.limits();
		this.pathLimits = new PathLimits(limits.maxResponseSizeMb(), limits.maxPathSeconds(), limits.maxPathMemoryMb());
		this.calculationLimits = new CalculationLimits(limits.maxExpressionMemoryMb(), limits.maxExpressionSeconds());
		message.globalVariables().forEach((name, variable) -> {
			if (variable.secret() != null) {
				// The preparation copies this set for each text with the secret. A copy of a set from Set.copyOf is the
				// same object, so it needs no memory.
				secretVariables.put(name, Set.copyOf(variable.addresses()));
			}
		});
		message.connectors()
			.forEach((key, connector) -> connectors.put(key, new SharedConnector(connector.config(),
					connector.authentication(), connector.publicValues(), connector.acceptedAddresses(),
					connector.refusalRules())));
	}

	List<String> loopsAround(String alias) {
		return sourceLists.loopsAround(alias);
	}

	PathLimits pathLimits() {
		return pathLimits;
	}

	CalculationLimits calculationLimits() {
		return calculationLimits;
	}

	boolean isSecret(String variable) {
		return secretVariables.containsKey(variable);
	}

	NodeInput of(WorkflowNode node) {
		return switch (node.type()) {
			case OPERATION -> new NodeInput(node.alias(), node.path(), node.fields(), pathLimits, calculationLimits,
					message.limits().maxPages(), secretVariables, connectorOf(node), node.timeLimit(), node.retry(),
					node.split(), sourceLists);
			case REQUEST -> new NodeInput(node.alias(), node.path(), node.fields(), pathLimits, calculationLimits, 1,
					secretVariables, null, node.timeLimit(), node.retry(), node.split(), sourceLists);
			case SCRIPT, IF, LOOP, PARALLEL ->
				new NodeInput(node.alias(), node.path(), node.fields(), pathLimits, calculationLimits, secretVariables);
		};
	}

	private NodeConnector connectorOf(WorkflowNode node) {
		ConnectorData connector = message.connectors().get(node.connector());
		return new NodeConnector(connectors.get(node.connector()), message.operations().get(node.alias()),
				new RequestLimits(Duration.ofSeconds(connector.timeoutSeconds()), connector.tlsCertificateCheck(),
						RequestLimits.MAX_STEP_RESPONSE_BYTES));
	}

}
