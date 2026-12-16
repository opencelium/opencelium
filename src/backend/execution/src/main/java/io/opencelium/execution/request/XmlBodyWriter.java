package io.opencelium.execution.request;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Items;

/**
 * Writes the body of an XML media type as an XML 1.0 document in UTF-8, without white space between the elements. The
 * 1 top-level field is the root element, which is always in the document, also without a value, as an empty element. In
 * the fields below it:
 * <ul>
 * <li>A field {@code @name} is an attribute of its element, {@code @xmlns:prefix} is a namespace declaration, and
 * {@code #text} is the text of its element. Each of them is in the document only with a default value.</li>
 * <li>Each other field is an element. A scalar field is an element when it has a default value. An object field is an
 * element when it is required or when a child field gives an attribute, a text or an element.</li>
 * <li>An array field has no element of its own: it gives 1 element for each indexed field, with the name of that
 * indexed field, in the order of the indexes, and then 1 element with the name of the array field from its
 * {@code items} when the {@code items} is an object that gives a value.</li>
 * </ul>
 * The texts and the attribute values are escaped. XML 1.0 cannot hold some characters, for example most control
 * characters, not even as a character reference, so the writer replaces each such character with U+FFFD; the document
 * stays well-formed whatever the value of an item is.
 */
final class XmlBodyWriter implements BodyWriter {

	private static final String DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";

	private static final String TEXT_FIELD = "#text";

	private static final char ATTRIBUTE_MARK = '@';

	private static final int REPLACEMENT = 0xFFFD;

	@Override
	public RequestBody write(Body body, Function<String, String> itemValue) {
		Optional<Element> root = root(body.fields(), itemValue);
		StringBuilder xml = new StringBuilder();
		if (root.isPresent()) {
			xml.append(DECLARATION);
			append(root.get(), xml);
		}
		return new RequestBody(body.contentType(), xml.toString());
	}

	/** The first top-level field with a name is the root element; it is in the document also without a value. */
	private static Optional<Element> root(List<Field> fields, Function<String, String> itemValue) {
		if (fields == null) {
			return Optional.empty();
		}
		for (Field field : fields) {
			if (field.name() != null) {
				Element empty = new Element(field.name(), List.of(), null, List.of());
				return Optional.of(FieldShape.isObject(field.type()) ? object(field.name(), field.fields(), itemValue)
						: elements(field, itemValue).stream().findFirst().orElse(empty));
			}
		}
		return Optional.empty();
	}

	/** The elements that a field gives: none, 1, or for an array 1 for each indexed field and for its items. */
	private static List<Element> elements(Field field, Function<String, String> itemValue) {
		if (field.name() == null) {
			return List.of();
		}
		if (FieldShape.isArray(field.type())) {
			List<Element> elements = new ArrayList<>();
			for (Field indexed : FieldShape.indexed(field.fields())) {
				elements.addAll(elements(indexed, itemValue));
			}
			elements.addAll(elements(field.name(), field.items(), itemValue));
			return elements;
		}
		if (FieldShape.isObject(field.type())) {
			Element element = object(field.name(), field.fields(), itemValue);
			return FieldShape.isRequired(field) || element.hasContent() ? List.of(element) : List.of();
		}
		return DefaultValue.text(field.value(), itemValue)
			.map(text -> List.of(new Element(field.name(), List.of(), text, List.of())))
			.orElse(List.of());
	}

	/** The elements that the shape of the elements of an array gives, with the name of the array. */
	private static List<Element> elements(String name, Items items, Function<String, String> itemValue) {
		if (items == null) {
			return List.of();
		}
		if (FieldShape.isObject(items.type())) {
			Element element = object(name, items.fields(), itemValue);
			return element.hasContent() ? List.of(element) : List.of();
		}
		if (FieldShape.isArray(items.type())) {
			return elements(name, items.items(), itemValue);
		}
		return List.of();
	}

	/** The element with the attributes, the text and the child elements of the child fields. */
	private static Element object(String name, List<Field> fields, Function<String, String> itemValue) {
		List<Attribute> attributes = new ArrayList<>();
		List<Element> children = new ArrayList<>();
		String text = null;
		if (fields != null) {
			for (Field field : fields) {
				String fieldName = field.name();
				if (fieldName == null) {
					continue;
				}
				if (TEXT_FIELD.equals(fieldName)) {
					text = DefaultValue.text(field.value(), itemValue).orElse(text);
				}
				else if (fieldName.charAt(0) == ATTRIBUTE_MARK) {
					DefaultValue.text(field.value(), itemValue)
						.ifPresent(value -> attributes.add(new Attribute(fieldName.substring(1), value)));
				}
				else {
					children.addAll(elements(field, itemValue));
				}
			}
		}
		return new Element(name, attributes, text, children);
	}

	private static void append(Element element, StringBuilder xml) {
		xml.append('<').append(element.name());
		for (Attribute attribute : element.attributes()) {
			xml.append(' ').append(attribute.name()).append("=\"");
			appendEscaped(attribute.value(), true, xml);
			xml.append('"');
		}
		if (element.text() == null && element.children().isEmpty()) {
			xml.append("/>");
			return;
		}
		xml.append('>');
		if (element.text() != null) {
			appendEscaped(element.text(), false, xml);
		}
		for (Element child : element.children()) {
			append(child, xml);
		}
		xml.append("</").append(element.name()).append('>');
	}

	/**
	 * Appends the text with the markup characters as entities. A carriage return, and in an attribute value a tab and a
	 * line feed too, are character references, because a reader changes the plain characters to a space or a line feed.
	 */
	private static void appendEscaped(String text, boolean attribute, StringBuilder xml) {
		text.codePoints().forEach(character -> {
			switch (character) {
				case '&' -> xml.append("&amp;");
				case '<' -> xml.append("&lt;");
				case '>' -> xml.append("&gt;");
				case '"' -> xml.append(attribute ? "&quot;" : "\"");
				case '\r' -> xml.append("&#13;");
				case '\n' -> xml.append(attribute ? "&#10;" : "\n");
				case '\t' -> xml.append(attribute ? "&#9;" : "\t");
				default -> xml.appendCodePoint(isXmlCharacter(character) ? character : REPLACEMENT);
			}
		});
	}

	/** The characters that XML 1.0 can hold; a surrogate without a partner is none. */
	private static boolean isXmlCharacter(int character) {
		return character == 0x9 || character == 0xA || character == 0xD || character >= 0x20 && character <= 0xD7FF
				|| character >= 0xE000 && character <= 0xFFFD || character >= 0x10000 && character <= 0x10FFFF;
	}

	/**
	 * An element of the document.
	 *
	 * @param name       the name of the element
	 * @param attributes the attributes in the order of the file
	 * @param text       the text of the element; {@code null} when it has none
	 * @param children   the child elements
	 */
	private record Element(String name, List<Attribute> attributes, String text, List<Element> children) {

		/** @return {@code true} when the element has an attribute, a text or a child element */
		boolean hasContent() {
			return !attributes.isEmpty() || text != null || !children.isEmpty();
		}

		/** Only the name: the text and the attributes can hold a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "Element[name=" + name + "]";
		}

	}

	/**
	 * An attribute of an element.
	 *
	 * @param name  the name of the attribute
	 * @param value the value of the attribute
	 */
	private record Attribute(String name, String value) {

		/** Only the name: the value can hold a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "Attribute[name=" + name + "]";
		}

	}

}
