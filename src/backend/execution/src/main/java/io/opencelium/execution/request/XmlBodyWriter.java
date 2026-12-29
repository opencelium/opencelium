package io.opencelium.execution.request;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Items;

final class XmlBodyWriter implements BodyWriter {

	private static final String DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";

	private static final String TEXT_FIELD = "#text";

	private static final char ATTRIBUTE_MARK = '@';

	private static final int REPLACEMENT = 0xFFFD;

	@Override
	public RequestBody write(Body body, UnaryOperator<String> fill, RequestText text) {
		Optional<Element> root = root(body.fields(), fill);
		if (root.isPresent()) {
			text.append(DECLARATION);
			append(root.get(), text);
		}
		return new RequestBody(body.contentType(), text.text());
	}

	private static Optional<Element> root(List<Field> fields, UnaryOperator<String> fill) {
		if (fields == null) {
			return Optional.empty();
		}
		for (Field field : fields) {
			if (field.name() != null) {
				Element empty = new Element(field.name(), List.of(), null, List.of());
				return Optional.of(FieldShape.isObject(field.type()) ? object(field.name(), field.fields(), fill)
						: elements(field, fill).stream().findFirst().orElse(empty));
			}
		}
		return Optional.empty();
	}

	private static List<Element> elements(Field field, UnaryOperator<String> fill) {
		if (field.name() == null) {
			return List.of();
		}
		if (FieldShape.isArray(field.type())) {
			List<Element> elements = new ArrayList<>();
			for (Field indexed : FieldShape.indexed(field.fields())) {
				elements.addAll(elements(indexed, fill));
			}
			elements.addAll(elements(field.name(), field.items(), fill));
			return elements;
		}
		if (FieldShape.isObject(field.type())) {
			Element element = object(field.name(), field.fields(), fill);
			return FieldShape.isRequired(field) || element.hasContent() ? List.of(element) : List.of();
		}
		return DefaultValue.text(field.value(), fill)
			.map(text -> List.of(new Element(field.name(), List.of(), text, List.of())))
			.orElse(List.of());
	}

	private static List<Element> elements(String name, Items items, UnaryOperator<String> fill) {
		if (items == null) {
			return List.of();
		}
		if (FieldShape.isObject(items.type())) {
			Element element = object(name, items.fields(), fill);
			return element.hasContent() ? List.of(element) : List.of();
		}
		if (FieldShape.isArray(items.type())) {
			return elements(name, items.items(), fill);
		}
		return List.of();
	}

	private static Element object(String name, List<Field> fields, UnaryOperator<String> fill) {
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
					text = DefaultValue.text(field.value(), fill).orElse(text);
				}
				else if (fieldName.charAt(0) == ATTRIBUTE_MARK) {
					DefaultValue.text(field.value(), fill)
						.ifPresent(value -> attributes.add(new Attribute(fieldName.substring(1), value)));
				}
				else {
					children.addAll(elements(field, fill));
				}
			}
		}
		return new Element(name, attributes, text, children);
	}

	private static void append(Element element, RequestText xml) {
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
	 * A character reference for a carriage return, and in an attribute also for a tab and a line feed: an XML reader
	 * changes the plain characters to a space or a line feed.
	 */
	private static void appendEscaped(String text, boolean attribute, RequestText xml) {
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

	/** XML 1.0 cannot hold the other characters, not even as a character reference. */
	private static boolean isXmlCharacter(int character) {
		return character == 0x9 || character == 0xA || character == 0xD || character >= 0x20 && character <= 0xD7FF
				|| character >= 0xE000 && character <= 0xFFFD || character >= 0x10000 && character <= 0x10FFFF;
	}

	private record Element(String name, List<Attribute> attributes, String text, List<Element> children) {

		boolean hasContent() {
			return !attributes.isEmpty() || text != null || !children.isEmpty();
		}

		/** Only the name: the other parts can hold a credential, and a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Element[name=" + name + "]";
		}

	}

	private record Attribute(String name, String value) {

		/** Only the name, because the value can hold a credential: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Attribute[name=" + name + "]";
		}

	}

}
