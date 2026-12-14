package io.opencelium.core.invoker.legacy;

import java.util.List;

import io.opencelium.core.invoker.model.XmlElement;

/**
 * The numbers of the start tags of a converted tree. The path writer of the check finds the element of an error by the
 * number of its start tag, so the numbers must grow in the order of the converted invoker, and the converter does not
 * keep the numbers of its old parts. This class makes a copy of a tree with the numbers from 0 in document order: an
 * element comes before its children, and a child element before the next one.
 */
final class DocumentOrder {

	private int next;

	private DocumentOrder() {
	}

	/**
	 * @param root the root element of a tree whose elements can have any numbers
	 * @return a copy of the tree with the numbers of the start tags in document order, from 0
	 */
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
