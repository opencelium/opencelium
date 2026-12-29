package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.invoker.rules.InvokerRules;

final class TestOperationChoice {

	private static final String OPERATIONS = "operations";

	private static final String TEST = "test";

	private TestOperationChoice() {
	}

	static Optional<Operation> replacement(LocatedInvoker model, InvokerRules rules) {
		return model.invoker()
			.operations()
			.stream()
			.filter(operation -> rules.canBeTestOperation(model, operation))
			.findFirst();
	}

	/** Needs no {@link DocumentOrder}: an attribute adds no start tag, so the numbers of the elements stay correct. */
	static XmlElement withTestOperation(XmlElement invoker, String id) {
		List<XmlElement> children = invoker.children();
		XmlElement[] changed = new XmlElement[children.size()];
		for (int i = 0; i < changed.length; i++) {
			XmlElement child = children.get(i);
			changed[i] = child.name().equals(OPERATIONS) ? operationsWithTest(child, id) : child;
		}
		return new XmlElement(invoker.name(), invoker.line(), invoker.order(),
				attributes(invoker, null).toArray(new String[0]), invoker.text(), changed);
	}

	private static XmlElement operationsWithTest(XmlElement operations, String id) {
		List<String> attributes = attributes(operations, TEST);
		attributes.add(TEST);
		attributes.add(id);
		return new XmlElement(operations.name(), operations.line(), operations.order(),
				attributes.toArray(new String[0]), operations.text(), operations.children().toArray(new XmlElement[0]));
	}

	private static List<String> attributes(XmlElement element, String except) {
		List<String> attributes = new ArrayList<>();
		for (int i = 0; i < element.attributeCount(); i++) {
			if (!element.attributeName(i).equals(except)) {
				attributes.add(element.attributeName(i));
				attributes.add(element.attributeValue(i));
			}
		}
		return attributes;
	}

}
