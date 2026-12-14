package io.opencelium.core.invoker.legacy;

import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.core.invoker.model.XmlElement;

/**
 * The change of the converted tree that the second pass makes for a pagination that breaks a rule of the pagination:
 * the element {@code pagination} goes away from its operation. The rules part decides which pagination breaks a rule,
 * and {@link SecondPass} asks it, so this class holds no rule.
 * <p>
 * A removed element changes the numbers of the start tags of all elements after it, and the path writer of the check
 * finds the element of an error by that number. So the result is a copy of the whole tree with new numbers, from 0 in
 * document order, like the tree that the conversion gives. The copy shares no element with the old tree.
 */
final class PaginationRemoval {

	private static final String OPERATIONS = "operations";

	private static final String OPERATION = "operation";

	private static final String PAGINATION = "pagination";

	private static final String ID = "id";

	private PaginationRemoval() {
	}

	/**
	 * @param invoker      the root element of a converted invoker
	 * @param operationIds the IDs of the operations that lose their pagination
	 * @return a copy of the invoker without the element {@code pagination} of each of these operations, with the numbers
	 *         of the start tags in document order
	 */
	static XmlElement without(XmlElement invoker, Set<String> operationIds) {
		return DocumentOrder.of(copy(invoker,
				child -> child.name().equals(OPERATIONS) ? operations(child, operationIds) : child));
	}

	private static XmlElement operations(XmlElement operations, Set<String> operationIds) {
		return copy(operations, operation -> loses(operation, operationIds) ? withoutPagination(operation) : operation);
	}

	private static boolean loses(XmlElement operation, Set<String> operationIds) {
		return operation.name().equals(OPERATION) && operationIds.contains(operation.attribute(ID));
	}

	private static XmlElement withoutPagination(XmlElement operation) {
		return copy(operation, part -> part.name().equals(PAGINATION) ? null : part);
	}

	/**
	 * @param change gives the element that takes the place of a child element; {@code null} drops the child element
	 * @return a copy of the element with the elements that {@code change} gives in place of its child elements
	 */
	private static XmlElement copy(XmlElement element, UnaryOperator<XmlElement> change) {
		ElementBuilder copy = new ElementBuilder(element.name(), element.line())
			.attributesOf(element, UnaryOperator.identity())
			.text(element.text());
		for (XmlElement child : element.children()) {
			XmlElement changed = change.apply(child);
			if (changed != null) {
				copy.child(changed);
			}
		}
		return copy.build();
	}

}
