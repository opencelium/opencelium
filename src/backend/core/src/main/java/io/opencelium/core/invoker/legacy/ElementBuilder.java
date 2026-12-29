package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.core.invoker.model.XmlElement;

final class ElementBuilder {

	private final String name;

	private final int line;

	private final List<String> attributes = new ArrayList<>();

	private final Set<String> attributeNames = new HashSet<>();

	private final List<XmlElement> children = new ArrayList<>();

	private String text = "";

	ElementBuilder(String name, int line) {
		this.name = name;
		this.line = line;
	}

	/** 2 old attributes can get 1 name, for example {@code visibility} and {@code access}: the first one stays. */
	ElementBuilder attribute(String attributeName, String value) {
		if (attributeNames.add(attributeName)) {
			attributes.add(attributeName);
			attributes.add(value);
		}
		return this;
	}

	ElementBuilder attributesOf(XmlElement old, UnaryOperator<String> rename) {
		for (int i = 0; i < old.attributeCount(); i++) {
			String converted = rename.apply(old.attributeName(i));
			if (converted != null) {
				attribute(converted, old.attributeValue(i));
			}
		}
		return this;
	}

	ElementBuilder text(String value) {
		this.text = value;
		return this;
	}

	ElementBuilder child(XmlElement child) {
		children.add(child);
		return this;
	}

	ElementBuilder children(Collection<XmlElement> more) {
		children.addAll(more);
		return this;
	}

	XmlElement build() {
		// The order 0 is not final: DocumentOrder numbers the whole tree at the end.
		return new XmlElement(name, line, 0, attributes.toArray(new String[0]), text,
				children.toArray(new XmlElement[0]));
	}

}
