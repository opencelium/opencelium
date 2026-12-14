package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.core.invoker.model.XmlElement;

/**
 * The builder of 1 element of the converted tree. The element has the line of its old part. Its number among the start
 * tags is not known yet: {@link DocumentOrder} gives the numbers when the whole tree is built, so the converter can
 * put an element at any place.
 * <p>
 * An element has no 2 attributes with 1 name. The old file has none, but 2 old attributes can get the same name when
 * a rule renames one of them, so the builder keeps the first attribute with a name in the order of the file, and it
 * drops each later one.
 */
final class ElementBuilder {

	private final String name;

	private final int line;

	private final List<String> attributes = new ArrayList<>();

	private final Set<String> attributeNames = new HashSet<>();

	private final List<XmlElement> children = new ArrayList<>();

	private String text = "";

	/**
	 * @param name the name of the converted element
	 * @param line the line of the old part that the element comes from
	 */
	ElementBuilder(String name, int line) {
		this.name = name;
		this.line = line;
	}

	/**
	 * Gives the element an attribute, after the attributes that it has. When the element has an attribute with this
	 * name already, the call changes nothing: the first attribute stays.
	 */
	ElementBuilder attribute(String attributeName, String value) {
		if (attributeNames.add(attributeName)) {
			attributes.add(attributeName);
			attributes.add(value);
		}
		return this;
	}

	/**
	 * Gives the element the attributes of its old part in the order of the file. When the names that {@code rename}
	 * gives are not different, the first attribute keeps its name and the later ones are dropped.
	 *
	 * @param old    the old part
	 * @param rename gives the name that the attribute has in the converted element; {@code null} drops the attribute
	 */
	ElementBuilder attributesOf(XmlElement old, UnaryOperator<String> rename) {
		for (int i = 0; i < old.attributeCount(); i++) {
			String converted = rename.apply(old.attributeName(i));
			if (converted != null) {
				attribute(converted, old.attributeValue(i));
			}
		}
		return this;
	}

	/** Gives the element its text; an empty text is no text. */
	ElementBuilder text(String value) {
		this.text = value;
		return this;
	}

	/** Gives the element a child element, after the child elements that it has. */
	ElementBuilder child(XmlElement child) {
		children.add(child);
		return this;
	}

	/** Gives the element the child elements, after the child elements that it has. */
	ElementBuilder children(Collection<XmlElement> more) {
		children.addAll(more);
		return this;
	}

	/** @return the element, with the number 0 among the start tags */
	XmlElement build() {
		return new XmlElement(name, line, 0, attributes.toArray(new String[0]), text,
				children.toArray(new XmlElement[0]));
	}

}
