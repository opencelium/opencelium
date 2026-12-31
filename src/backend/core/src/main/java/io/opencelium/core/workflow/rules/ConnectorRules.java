package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.workflow.ConnectorUse;

final class ConnectorRules {

	private ConnectorRules() {
	}

	static List<JsonPart> notUsable(JsonPart draft, UnaryOperator<Set<String>> usableKeys) {
		List<JsonPart> connectors = connectorsOf(draft);
		if (connectors.isEmpty()) {
			return List.of();
		}
		Set<String> usable = usableKeys
			.apply(connectors.stream().map(connector -> (String) connector.value()).collect(Collectors.toSet()));
		return connectors.stream().filter(connector -> !usable.contains(connector.value())).toList();
	}

	static List<ConnectorUse> usesOf(JsonPart draft) {
		return connectorsOf(draft).stream()
			.map(connector -> new ConnectorUse((String) connector.value(),
					(String) Findings.nodeOf(connector).step(), Findings.pointer(connector.steps()),
					(String) connector.parent().at(NodeRules.OPERATION).value()))
			.toList();
	}

	/// The connector field of each node that names a connector, also in a draft with errors.
	static List<JsonPart> connectorsOf(JsonPart draft) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return List.of();
		}
		return nodes.children()
			.filter(node -> connectorKeyOf(node).isPresent())
			.map(node -> node.at(NodeRules.CONNECTOR))
			.toList();
	}

	static boolean hasConnector(JsonPart node) {
		return NodeRules.typeOf(node).filter(NodeType.OPERATION::equals).isPresent() && node.has(NodeRules.CONNECTOR);
	}

	static Optional<String> connectorKeyOf(JsonPart node) {
		return hasConnector(node) && node.at(NodeRules.CONNECTOR).value() instanceof String key
				&& StoredJson.keepsText(key) ? Optional.of(key) : Optional.empty();
	}

}
