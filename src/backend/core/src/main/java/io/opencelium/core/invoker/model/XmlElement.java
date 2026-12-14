package io.opencelium.core.invoker.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * An element of an invoker file as the XML reader found it: the name, the position, the attributes, the text and the
 * child elements. The names are the names of the file, without a namespace.
 * <p>
 * A file can hold millions of elements, so the element is small: the attributes are 1 array of names and values in the
 * order of the file, the names are the symbols of the XML reader that the elements share, and an element without a
 * text, an attribute or a child element shares the empty text and the empty arrays. A text of only spaces, tabs and
 * line breaks is no text. The element is a class and not a record, so that the arrays stay inside it, and nothing
 * changes it after the constructor.
 * <p>
 * The position has 2 numbers. The line is for the reader of the check result. The order is the number of the start tag
 * among all start tags of the file, from 0: it is the same for the same file, it grows from an element to its first
 * child and from an element to the next one, and so it puts any 2 elements in the order of the file, also when they
 * stand on 1 line. The line alone cannot do this, and a file can have all its elements on 1 line. The order costs 4
 * bytes in an element, and an object of this size grows by 8 bytes (from 32 to 40 bytes with compressed references),
 * because the JVM aligns objects to 8 bytes.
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
	 * @param name       the name of the element
	 * @param line       the line where the start tag of the element ends, from 1
	 * @param order      the number of the start tag of the element among all start tags of the file, from 0
	 * @param attributes the name and the value of each attribute, in the order of the file: the name at an even index,
	 *                   its value at the next index. The element keeps the array, so the caller gives up the array.
	 * @param text       the text that stands directly in the element, from text, entities and CDATA sections: no text
	 *                   of a child element and no comment
	 * @param children   the child elements in the order of the file. The element keeps the array, so the caller gives
	 *                   up the array.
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

	/** @return the line where the start tag of the element ends, from 1 */
	public int line() {
		return line;
	}

	/** @return the number of the start tag of the element among all start tags of the file, from 0 */
	public int order() {
		return order;
	}

	/** @return the number of attributes */
	public int attributeCount() {
		return attributes.length / 2;
	}

	/** @return the name of the attribute at the index, in the order of the file */
	public String attributeName(int index) {
		return attributes[2 * index];
	}

	/** @return the value of the attribute at the index, in the order of the file */
	public String attributeValue(int index) {
		return attributes[2 * index + 1];
	}

	/**
	 * @param attributeName the name of an attribute
	 * @return the value of the attribute; {@code null} when the element has none
	 */
	public String attribute(String attributeName) {
		for (int i = 0; i < attributes.length; i += 2) {
			if (attributes[i].equals(attributeName)) {
				return attributes[i + 1];
			}
		}
		return null;
	}

	/** @return the text of the element; empty when it has none, also when it has only spaces and line breaks */
	public String text() {
		return text;
	}

	/** @return {@code true} when the element has a text */
	public boolean hasText() {
		return !text.isEmpty();
	}

	/** @return the text of an element that can have none: the text; {@code null} when the element has none */
	public String value() {
		return text.isEmpty() ? null : text;
	}

	/** @return the child elements in the order of the file, as a view of the children that nobody can change */
	public List<XmlElement> children() {
		return children.length == 0 ? List.of() : Collections.unmodifiableList(Arrays.asList(children));
	}

	/**
	 * @param childName the name of a child element
	 * @return the first child element with the name; {@code null} when the element has none
	 */
	public XmlElement child(String childName) {
		for (XmlElement child : children) {
			if (child.name.equals(childName)) {
				return child;
			}
		}
		return null;
	}

	/**
	 * @param childName the name of a child element
	 * @return the child elements with the name, in the order of the file
	 */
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
