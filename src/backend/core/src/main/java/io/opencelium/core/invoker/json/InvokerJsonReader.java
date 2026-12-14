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

/**
 * Reads the JSON form of an invoker into the element tree of the invoker format, so that the check of an invoker file
 * can examine a JSON form. The description of the format gives the element and the attribute of each field. The sample
 * body of a request and of a response is no part of the model, so the reader does not read it, and it does not read the
 * fields of the read that no change uses: the invoker key, the owner and the icon. An element of a JSON form has no line
 * number, and the order of the elements is the order of the fields of the JSON form.
 * <p>
 * The reader judges nothing: a JSON value of another type than the format has at its place goes into the tree as it
 * is, and the structure check gives the error. A text, a number or a boolean is the text of an element, or the value of
 * an attribute. An array at the place of 1 element gives that element once for each item, and an item {@code null} is an
 * empty element. A field {@code null} is a missing field. A field that the format does not have, and each field of an
 * object at the place of a text or of an array, is an unknown element, whose content nobody reads. So the reader goes
 * only as deep as the format does, and it stops at the first level that the format does not describe. The name of an
 * unknown element is its key behind a marker, in a form that has no {@code /}, {@code @}, {@code [} and {@code ]}, so
 * that the element path stays 1 path whatever the key is, and the check never takes the key for the name of an element
 * of the format; {@link JsonFields#unknownName} gives it, and the JSONPath of the element reads the key back. An
 * attribute of a list element is a field of the parent object, so the parent has the unknown element for such a field
 * that is no text, number or boolean.
 */
final class InvokerJsonReader {

	/** The line of each element: a JSON form has no lines, and a change gives no line number. */
	private static final int NO_LINE = 1;

	private static final String VALUE = "value";

	/** The fields of the read of an invoker that a change does not use. */
	private static final Set<String> READ_ONLY_FIELDS = Set.of("key", "owner", "icon");

	/** The name of the unknown element that stands for an array inside an array. */
	private static final String NESTED_ARRAY = "[]";

	private static final String[] NO_ATTRIBUTES = new String[0];

	private static final XmlElement[] NO_CHILDREN = new XmlElement[0];

	private InvokerJsonReader() {
	}

	/**
	 * @param format   the description of the format of the invoker
	 * @param jsonForm the fields of the JSON object of the invoker, as a JSON parser gives them: maps, lists, texts,
	 *                 numbers, booleans and {@code null}
	 * @return the root element of the element tree of the JSON form
	 */
	static XmlElement read(InvokerFormat format, Map<String, Object> jsonForm) {
		return new Reading(format).object(format.rootElement().name(), format.rootElement(), jsonForm);
	}

	/** What a field of the JSON object of an element stands for. */
	private enum Kind {

		ATTRIBUTE, LIST_ATTRIBUTE, TEXT, CHILD, SKIPPED

	}

	/**
	 * @param kind        what the field stands for
	 * @param element     the name of the child element of a {@link Kind#CHILD}
	 * @param description the description of that child element in its parent
	 */
	private record Field(Kind kind, String element, Element description) {

		static final Field ATTRIBUTE = new Field(Kind.ATTRIBUTE, null, null);

		static final Field LIST_ATTRIBUTE = new Field(Kind.LIST_ATTRIBUTE, null, null);

		static final Field TEXT = new Field(Kind.TEXT, null, null);

		static final Field SKIPPED = new Field(Kind.SKIPPED, null, null);

	}

	/**
	 * The read of 1 JSON form. The elements get the numbers of their start tags in the order in which the reader makes
	 * them, which is the order of the document: an element takes its number before its children.
	 */
	private static final class Reading {

		private final InvokerFormat format;

		/** The fields of each description, found by identity, because a description is a deep value. */
		private final Map<Element, Map<String, Field>> fieldsOf = new IdentityHashMap<>();

		private int nextOrder;

		Reading(InvokerFormat format) {
			this.format = format;
		}

		/** The element of a JSON object: its fields are attributes, the text, and child elements. */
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

		/**
		 * The elements of a field that is a child element: a list element for an array field, else 1 element for each
		 * item of the value, which is the value itself when it is no array.
		 */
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

		/**
		 * A list element: its attributes are fields of the object of the parent, for example the field {@code test}
		 * for the element {@code operations}, and its children are the items of the array. The parent reads the field
		 * of an attribute that is no text, number or boolean as an unknown element of its own, so that the error names
		 * the field of the parent.
		 */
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

		/** The element of 1 value at the place of 1 element: an object is read by its description, else it is a text. */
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

		/**
		 * The text of a value that is a text, a number or a boolean. An object or an array cannot be the value of an
		 * attribute or the text of an element, so it becomes an unknown element with the name of the field, and the
		 * attribute or the text is missing.
		 *
		 * @param missing what the caller has for a field without a value
		 * @return the text; {@code missing} for no value and for an object or an array
		 */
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

		/** The element of a field that the format does not have; its name is the key of the field, as an element name. */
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

		/** A decimal has the text that reads back as an equal decimal, so that a default value keeps each digit. */
		private static String text(Object scalar) {
			return scalar instanceof BigDecimal decimal ? DefaultValueText.of(decimal) : scalar.toString();
		}

	}

}
