package io.opencelium.core.workflow.rules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.core.workflow.shared.JsonComparison;

/**
 * The comparison of the nodes of a body with the stored nodes, and of the order that gives each node its place. A node has
 * a change when a field other than its name differs from the stored node of the same alias, as {@link JsonComparison}
 * compares 2 JSON values.
 */
final class NodeComparison {

	private NodeComparison() {
	}

	/**
	 * @param node        a node of a body, any JSON value
	 * @param storedNodes the nodes of the stored workflow by alias, each as a JSON value
	 * @return {@code true} when the stored workflow has the node, and no field other than the name differs
	 */
	static boolean isUnchanged(JsonPart node, Map<String, ?> storedNodes) {
		return node.value() instanceof Map<?, ?> fields
				&& storedNodes.get(node.step()) instanceof Map<?, ?> storedFields
				&& JsonComparison.isSameValue(withoutName(fields), withoutName(storedFields));
	}

	/**
	 * Compares all nodes and the order. A new node and a removed node are a change, and also nodes or an order with an
	 * incorrect JSON type. In the order, a missing list of an entry and an empty list are different.
	 *
	 * @param draft       the draft of a body, any JSON value
	 * @param storedNodes the nodes of the stored workflow by alias, each as a JSON value
	 * @param storedOrder the entries of the order of the stored workflow, each as a JSON value
	 * @return {@code true} when the draft has each stored node without a change, no other node, and the stored order
	 */
	static boolean hasOnlyUnchangedNodesInTheSameOrder(JsonPart draft, Map<String, ?> storedNodes,
			List<?> storedOrder) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		// The aliases of the nodes differ, so the same number of nodes and a stored node for each leave no removed node.
		return nodes.isObject() && nodes.children().count() == storedNodes.size()
				&& nodes.children().allMatch(node -> isUnchanged(node, storedNodes))
				&& JsonComparison.isSameValue(draft.at(WorkflowRules.ORDER).value(), storedOrder);
	}

	/** Only the name of the node itself: a key {@code name} in the values of its request stays. */
	private static Map<?, ?> withoutName(Map<?, ?> node) {
		Map<?, ?> fields = new HashMap<>(node);
		fields.remove(NodeRules.NAME);
		return fields;
	}

}
