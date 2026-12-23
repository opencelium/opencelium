package io.opencelium.core.workflow.rules;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * The comparison of a node of a body with the stored node of the same alias. A node has a change when a field other
 * than its name differs. The 2 nodes come from 2 readers, which can give 1 number in 2 Java types or with different
 * digits, for example 1 and 1.0, so the comparison uses the value of a number. The order of the keys of an object has no
 * effect, and a key with {@code null} and a missing key are different.
 * <p>
 * The comparison uses recursion. It needs no limit of its own, because a draft with too many levels does not get here.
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
				&& sameObject(withoutName(fields), withoutName(storedFields));
	}

	/** Only the name of the node itself: a key {@code name} in the values of its request stays. */
	private static Map<?, ?> withoutName(Map<?, ?> node) {
		Map<?, ?> fields = new HashMap<>(node);
		fields.remove(NodeRules.NAME);
		return fields;
	}

	private static boolean sameValue(Object one, Object other) {
		return switch (one) {
			case Map<?, ?> object -> other instanceof Map<?, ?> otherObject && sameObject(object, otherObject);
			case List<?> list -> other instanceof List<?> otherList && sameList(list, otherList);
			case Number number -> other instanceof Number otherNumber && sameNumber(number, otherNumber);
			case null, default -> Objects.equals(one, other);
		};
	}

	private static boolean sameObject(Map<?, ?> one, Map<?, ?> other) {
		return one.size() == other.size() && one.entrySet()
			.stream()
			.allMatch(field -> other.containsKey(field.getKey())
					&& sameValue(field.getValue(), other.get(field.getKey())));
	}

	private static boolean sameList(List<?> one, List<?> other) {
		return one.size() == other.size()
				&& IntStream.range(0, one.size()).allMatch(i -> sameValue(one.get(i), other.get(i)));
	}

	private static boolean sameNumber(Number one, Number other) {
		return decimalOf(one).compareTo(decimalOf(other)) == 0;
	}

	private static BigDecimal decimalOf(Number number) {
		return number instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
	}

}
