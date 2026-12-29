package io.opencelium.core.invoker.legacy;

import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.core.invoker.model.XmlElement;

final class PaginationRemoval {

	private static final String OPERATIONS = "operations";

	private static final String OPERATION = "operation";

	private static final String PAGINATION = "pagination";

	private static final String ID = "id";

	private PaginationRemoval() {
	}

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
