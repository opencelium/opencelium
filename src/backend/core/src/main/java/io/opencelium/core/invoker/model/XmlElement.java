package io.opencelium.core.invoker.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A file can have millions of elements, so an element is small: 1 array for the attributes, shared objects for the
 * empty parts, and 40 bytes for the object itself.
 */
public final class XmlElement {

	private static final String[] NO_ATTRIBUTES = new String[0];

	private static final XmlElement[] NO_CHILDREN = new XmlElement[0];

	private final String name;

	private final int line;

	private final int order;

	private final String[] attributes;

	private final String text;

	private final XmlElement[] children;

	/**
	 * The element keeps the 2 arrays, so the caller must not change them later. The attributes are a name at each even
	 * index and its value at the next index.
	 */
	public XmlElement(String name, int line, int order, String[] attributes, String text, XmlElement[] children) {
		this.name = name;
		this.line = line;
		this.order = order;
		this.attributes = attributes.length == 0 ? NO_ATTRIBUTES : attributes;
		this.text = hasContent(text) ? text : "";
		this.children = children.length == 0 ? NO_CHILDREN : children;
	}

	public String name() {
		return name;
	}

	public int line() {
		return line;
	}

	/**
	 * The number of the start tag in the file. It must grow in the order of the file, also from an element to its
	 * children: the element paths and the order of the errors come from it. The line is not sufficient, because a file
	 * can be 1 line.
	 */
	public int order() {
		return order;
	}

	public int attributeCount() {
		return attributes.length / 2;
	}

	public String attributeName(int index) {
		return attributes[2 * index];
	}

	public String attributeValue(int index) {
		return attributes[2 * index + 1];
	}

	public String attribute(String attributeName) {
		for (int i = 0; i < attributes.length; i += 2) {
			if (attributes[i].equals(attributeName)) {
				return attributes[i + 1];
			}
		}
		return null;
	}

	public String text() {
		return text;
	}

	public boolean hasText() {
		return !text.isEmpty();
	}

	public String value() {
		return text.isEmpty() ? null : text;
	}

	public List<XmlElement> children() {
		return children.length == 0 ? List.of() : Collections.unmodifiableList(Arrays.asList(children));
	}

	public XmlElement child(String childName) {
		for (XmlElement child : children) {
			if (child.name.equals(childName)) {
				return child;
			}
		}
		return null;
	}

	public List<XmlElement> children(String childName) {
		List<XmlElement> named = new ArrayList<>();
		for (XmlElement child : children) {
			if (child.name.equals(childName)) {
				named.add(child);
			}
		}
		return named;
	}

	private static boolean hasContent(String text) {
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character != ' ' && character != '\t' && character != '\n' && character != '\r') {
				return true;
			}
		}
		return false;
	}

}
