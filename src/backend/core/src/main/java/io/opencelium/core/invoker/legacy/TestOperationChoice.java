package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.invoker.rules.InvokerRules;

/**
 * The rule of the second pass of the conversion for the test operation. When the old test operation became an
 * authentication step, the converted invoker has no test operation, and a connector test needs one. The first operation
 * of the converted invoker that a connector test can execute becomes the test operation, and when no operation can run
 * in a connector test, the invoker keeps no test operation.
 * <p>
 * Whether a connector test can execute an operation is a rule of the check, so the rules part answers it for the model
 * of the converted invoker, and the converter has no copy of the rule. The warning of the old test operation and its
 * place in the order of the file are a part of {@link SecondPass}.
 */
final class TestOperationChoice {

	private static final String OPERATIONS = "operations";

	private static final String TEST = "test";

	private TestOperationChoice() {
	}

	/**
	 * @param model the invoker model of the converted invoker, with its origins
	 * @param rules the rules of the check
	 * @return the first operation of the converted invoker that a connector test can execute; empty when there is none
	 */
	static Optional<Operation> replacement(LocatedInvoker model, InvokerRules rules) {
		return model.invoker()
			.operations()
			.stream()
			.filter(operation -> rules.canBeTestOperation(model, operation))
			.findFirst();
	}

	/**
	 * Gives the element {@code operations} the attribute {@code test}. The new attribute adds no start tag, so each
	 * element keeps its number among the start tags, and the path writer of the check finds the elements of the new tree
	 * as it finds those of the old one. So the copy holds only the invoker and the element {@code operations}, and the
	 * other elements are shared with the old tree: nothing changes an element after its constructor.
	 *
	 * @return a copy of the invoker whose element {@code operations} has the test operation with the ID
	 */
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

	/**
	 * @param except the name of an attribute to leave out; {@code null} leaves out none
	 * @return the name and the value of each attribute of the element in the order of the file, as 1 list
	 */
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
