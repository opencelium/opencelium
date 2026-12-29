package io.opencelium.core.workflow.rules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.core.workflow.shared.JsonComparison;

final class NodeComparison {

	private NodeComparison() {
	}

	static boolean isUnchanged(JsonPart node, Map<String, ?> storedNodes) {
		return node.value() instanceof Map<?, ?> fields
				&& storedNodes.get(node.step()) instanceof Map<?, ?> storedFields
				&& JsonComparison.isSameValue(withoutName(fields), withoutName(storedFields));
	}

	static boolean hasOnlyUnchangedNodesInTheSameOrder(JsonPart draft, Map<String, ?> storedNodes,
			List<?> storedOrder) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		// The same number of nodes, because a removed node is a change too.
		return nodes.isObject() && nodes.children().count() == storedNodes.size()
				&& nodes.children().allMatch(node -> isUnchanged(node, storedNodes))
				&& JsonComparison.isSameValue(draft.at(WorkflowRules.ORDER).value(), storedOrder);
	}

	private static Map<?, ?> withoutName(Map<?, ?> node) {
		Map<?, ?> fields = new HashMap<>(node);
		fields.remove(NodeRules.NAME);
		return fields;
	}

}
