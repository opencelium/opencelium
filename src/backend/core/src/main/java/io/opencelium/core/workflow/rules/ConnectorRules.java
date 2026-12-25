package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.workflow.ConnectorUse;

/**
 * The rule of the connector of a connector operation: the OpenCelium user can use it. These rules only find the
 * connector keys of the nodes, and the caller knows which of them the OpenCelium user can use. An unknown connector key
 * and a connector without a sufficient access level are the same case here, so a finding does not show that a connector
 * exists. For the start of a run, they give the connector of each node with its place, and the caller examines it.
 */
final class ConnectorRules {

	private ConnectorRules() {
	}

	/**
	 * @param draft      the draft, a JSON object whose nodes can break each of their rules
	 * @param usableKeys gives the keys of a set of connector keys that the OpenCelium user can use; called 1 time with
	 *                   the keys of all nodes, and not for a draft without a readable connector key, because a call can
	 *                   be a query of the database
	 * @return the field with the connector key of each node whose connector the OpenCelium user cannot use. A missing
	 *         key and a key that is no text have an error of their own, so the result leaves them out.
	 */
	static List<JsonPart> notUsable(JsonPart draft, UnaryOperator<Set<String>> usableKeys) {
		List<JsonPart> connectors = connectorsOf(draft);
		if (connectors.isEmpty()) {
			return List.of();
		}
		Set<String> usable = usableKeys
			.apply(connectors.stream().map(connector -> (String) connector.value()).collect(Collectors.toSet()));
		return connectors.stream().filter(connector -> !usable.contains(connector.value())).toList();
	}

	/**
	 * @param draft the draft of a stored workflow
	 * @return the connector key, the alias, the place and the operation of each node with a connector, in the order of the
	 *         nodes
	 */
	static List<ConnectorUse> usesOf(JsonPart draft) {
		return connectorsOf(draft).stream()
			.map(connector -> new ConnectorUse((String) connector.value(),
					(String) Findings.nodeOf(connector).step(), Findings.pointer(connector.steps()),
					(String) connector.parent().at(NodeRules.OPERATION).value()))
			.toList();
	}

	/** The field with the connector key of each node that has a readable one. */
	private static List<JsonPart> connectorsOf(JsonPart draft) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return List.of();
		}
		return nodes.children()
			.filter(node -> connectorKeyOf(node).isPresent())
			.map(node -> node.at(NodeRules.CONNECTOR))
			.toList();
	}

	/**
	 * @param node the value of an alias in the nodes of a draft, which can be any JSON value
	 * @return {@code true} for a connector operation with the field of its connector, also when the value of the field is
	 *         incorrect
	 */
	static boolean hasConnector(JsonPart node) {
		return NodeRules.typeOf(node).filter(NodeType.OPERATION::equals).isPresent() && node.has(NodeRules.CONNECTOR);
	}

	/**
	 * @param node the value of an alias in the nodes of a draft, which can be any JSON value
	 * @return the connector key of a connector operation; empty for a node without a connector, and for a value that is no
	 *         text or that the database does not keep, because no connector can have it
	 */
	static Optional<String> connectorKeyOf(JsonPart node) {
		return hasConnector(node) && node.at(NodeRules.CONNECTOR).value() instanceof String key
				&& StoredJson.keepsText(key) ? Optional.of(key) : Optional.empty();
	}

}
