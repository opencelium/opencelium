package io.opencelium.core.workflow.rules;

import java.util.HashMap;
import java.util.Map;

import io.opencelium.core.workflow.shared.JsonComparison;

/**
 * The comparison of a node of a body with the stored node of the same alias. A node has a change when a field other
 * than its name differs, as {@link JsonComparison} compares 2 JSON values.
 */
final class NodeComparison {

	private NodeComparison() {
	}

	/**
	 * @param node   the node of a body, any JSON value
	 * @param stored the stored node with the same alias; {@code null} when the stored workflow has no such node
	 * @return {@code true} when the stored workflow has the node, and no field other than the name differs
	 */
	static boolean isUnchanged(Object node, Object stored) {
		return node instanceof Map<?, ?> fields && stored instanceof Map<?, ?> storedFields
				&& JsonComparison.isSameValue(withoutName(fields), withoutName(storedFields));
	}

	/** Only the name of the node itself: a key {@code name} in the values of its request stays. */
	private static Map<?, ?> withoutName(Map<?, ?> node) {
		Map<?, ?> fields = new HashMap<>(node);
		fields.remove(NodeRules.NAME);
		return fields;
	}

}
