package io.opencelium.core.invoker.json;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.InvokerFormat.Attribute;
import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;
import io.opencelium.common.invoker.InvokerFormat.TextKind;
import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.DefaultValueText;
import io.opencelium.core.invoker.model.XmlElement;

final class InvokerJsonReader {

	private static final int NO_LINE = 1;

	private static final String VALUE = "value";

	private static final Set<String> READ_ONLY_FIELDS = Set.of("key", "owner", "icon");

	private static final String NESTED_ARRAY = "[]";

	private static final String[] NO_ATTRIBUTES = new String[0];

	private static final XmlElement[] NO_CHILDREN = new XmlElement[0];

	private InvokerJsonReader() {
	}

	static XmlElement read(InvokerFormat format, Map<String, Object> jsonForm) {
		return new Reading(format).object(format.rootElement().name(), format.rootElement(), jsonForm);
	}

	private enum Kind {

		ATTRIBUTE, LIST_ATTRIBUTE, TEXT, CHILD, SKIPPED

	}

	private record Field(Kind kind, String element, Element description) {

		static final Field ATTRIBUTE = new Field(Kind.ATTRIBUTE, null, null);

		static final Field LIST_ATTRIBUTE = new Field(Kind.LIST_ATTRIBUTE, null, null);

		static final Field TEXT = new Field(Kind.TEXT, null, null);

		static final Field SKIPPED = new Field(Kind.SKIPPED, null, null);

	}

	private static final class Reading {

		private final InvokerFormat format;

		// By identity: the hash code of a description reads its whole content, and each JSON object asks for its
		// description.
		private final Map<Element, Map<String, Field>> fieldsOf = new IdentityHashMap<>();

		private int nextOrder;

		Reading(InvokerFormat format) {
			this.format = format;
		}

		XmlElement object(String name, Element description, Map<?, ?> object) {
			int order = nextOrder++;
			Map<String, Field> fields = fields(description);
			List<String> attributes = new ArrayList<>();
			List<XmlElement> children = new ArrayList<>();
			String text = "";
			for (Map.Entry<?, ?> entry : object.entrySet()) {
				String field = String.valueOf(entry.getKey());
				Object value = entry.getValue();
				Field known = fields.get(field);
				if (known == null) {
					children.add(unknown(field));
					continue;
				}
				switch (known.kind()) {
					case ATTRIBUTE -> attribute(field, value, attributes, children);
					case LIST_ATTRIBUTE -> {
						if (value != null && !isScalar(value)) {
							children.add(unknown(field));
						}
					}
					case TEXT -> text = scalarText(field, value, children, text);
					case CHILD -> children.addAll(childElements(known, value, object));
					case SKIPPED -> {
					}
				}
			}
			return build(name, order, attributes, text, children);
		}

		private Map<String, Field> fields(Element description) {
			return fieldsOf.computeIfAbsent(description, this::describe);
		}

		private Map<String, Field> describe(Element description) {
			Map<String, Field> fields = new HashMap<>();
			description.attributes().forEach(attribute -> fields.put(attribute.name(), Field.ATTRIBUTE));
			if (description.text() != TextKind.NONE) {
				fields.put(VALUE, Field.TEXT);
			}
			for (Child child : description.children()) {
				Element childDescription = format.element(description.name(), child.element()).orElseThrow();
				fields.put(JsonFields.propertyName(childDescription, child),
						new Field(Kind.CHILD, child.element(), childDescription));
				if (JsonFields.BODY_ELEMENT.equals(child.element())) {
					fields.put(JsonFields.SAMPLE_BODY, Field.SKIPPED);
				}
				if (JsonFields.isList(childDescription)) {
					childDescription.attributes().forEach(attribute -> fields.put(attribute.name(), Field.LIST_ATTRIBUTE));
				}
			}
			if (description == format.rootElement()) {
				READ_ONLY_FIELDS.forEach(name -> fields.put(name, Field.SKIPPED));
			}
			return fields;
		}

		private List<XmlElement> childElements(Field child, Object value, Map<?, ?> parent) {
			if (value == null) {
				return List.of();
			}
			if (JsonFields.isList(child.description())) {
				return List.of(listElement(child.element(), child.description(), value, parent));
			}
			List<XmlElement> elements = new ArrayList<>();
			for (Object item : value instanceof List<?> items ? items : List.of(value)) {
				elements.add(element(child.element(), child.description(), item));
			}
			return elements;
		}

		private XmlElement listElement(String name, Element description, Object value, Map<?, ?> parent) {
			int order = nextOrder++;
			List<String> attributes = new ArrayList<>();
			List<XmlElement> children = new ArrayList<>();
			for (Attribute attribute : description.attributes()) {
				Object attributeValue = parent.get(attribute.name());
				if (attributeValue != null && isScalar(attributeValue)) {
					attributes.add(attribute.name());
					attributes.add(text(attributeValue));
				}
			}
			String text = "";
			if (value instanceof List<?> items) {
				Child item = description.children().get(0);
				Element itemDescription = format.element(name, item.element()).orElseThrow();
				for (Object each : items) {
					children.add(element(item.element(), itemDescription, each));
				}
			}
			else if (value instanceof Map<?, ?> object) {
				children.addAll(unknownElements(object.keySet()));
			}
			else {
				text = text(value);
			}
			return build(name, order, attributes, text, children);
		}

		private XmlElement element(String name, Element description, Object value) {
			if (value instanceof Map<?, ?> object && !JsonFields.isTextOnly(description)) {
				return object(name, description, object);
			}
			int order = nextOrder++;
			List<XmlElement> children = switch (value) {
				case Map<?, ?> object -> unknownElements(object.keySet());
				case List<?> _ -> List.of(unknown(NESTED_ARRAY));
				case null, default -> List.of();
			};
			boolean hasText = value != null && isScalar(value);
			return build(name, order, List.of(), hasText ? text(value) : "", children);
		}

		private void attribute(String name, Object value, List<String> attributes, List<XmlElement> children) {
			String text = scalarText(name, value, children, null);
			if (text != null) {
				attributes.add(name);
				attributes.add(text);
			}
		}

		private String scalarText(String field, Object value, List<XmlElement> children, String missing) {
			if (value == null) {
				return missing;
			}
			if (isScalar(value)) {
				return text(value);
			}
			children.add(unknown(field));
			return missing;
		}

		private List<XmlElement> unknownElements(Collection<?> names) {
			List<XmlElement> elements = new ArrayList<>();
			for (Object name : names) {
				elements.add(unknown(String.valueOf(name)));
			}
			return elements;
		}

		private XmlElement unknown(String key) {
			return new XmlElement(JsonFields.unknownName(key), NO_LINE, nextOrder++, NO_ATTRIBUTES, "", NO_CHILDREN);
		}

		private static XmlElement build(String name, int order, List<String> attributes, String text,
				List<XmlElement> children) {
			return new XmlElement(name, NO_LINE, order, attributes.toArray(NO_ATTRIBUTES), text,
					children.toArray(NO_CHILDREN));
		}

		private static boolean isScalar(Object value) {
			return !(value instanceof Map<?, ?>) && !(value instanceof List<?>);
		}

		private static String text(Object scalar) {
			return scalar instanceof BigDecimal decimal ? DefaultValueText.of(decimal) : scalar.toString();
		}

	}

}
