package io.opencelium.core.invoker.legacy;

import java.util.List;

import io.opencelium.core.invoker.model.XmlElement;

/**
 * The path writer of the check finds the element of an error by this number, so the numbers must follow the order of
 * the converted tree and not the order of the old file.
 */
final class DocumentOrder {

	private int next;

	private DocumentOrder() {
	}

	static XmlElement of(XmlElement root) {
		return new DocumentOrder().number(root);
	}

	private XmlElement number(XmlElement element) {
		int order = next++;
		List<XmlElement> children = element.children();
		XmlElement[] numbered = new XmlElement[children.size()];
		for (int i = 0; i < numbered.length; i++) {
			numbered[i] = number(children.get(i));
		}
		String[] attributes = new String[2 * element.attributeCount()];
		for (int i = 0; i < element.attributeCount(); i++) {
			attributes[2 * i] = element.attributeName(i);
			attributes[2 * i + 1] = element.attributeValue(i);
		}
		return new XmlElement(element.name(), element.line(), order, attributes, element.text(), numbered);
	}

}
