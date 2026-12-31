package io.opencelium.common.invoker;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.opencelium.common.invoker.InvokerFormat.Attribute;
import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;

/**
 * The 2 files of the invoker format, derived from its description: the XSD file of the XML form and the JSON schema of
 * the JSON form. The repository holds both files, and a test compares them with the derived texts, so that a file
 * never differs from the check.
 * <p>
 * The text of each file has the line feed as its line separator and ends with a line feed, on each platform.
 * <p>
 * The description of an element gives its type in the XSD file and its definition in the JSON schema, by the name of
 * the element. A parent element can give its own description to a child element whose name has another description
 * too, for example the operation in the element {@code authentication}: that type and that definition have the name
 * of the parent before the name of the element, for example {@code authenticationOperation}.
 */
final class InvokerFormatFiles {

	private static final String JSON_SCHEMA_DIALECT = "https://json-schema.org/draft/2020-12/schema";

	/** The element of a request and of a response that becomes the property {@code schema}. */
	private static final String BODY_ELEMENT = "body";

	/** The property of a request and of a response that holds the sample body of the JSON form. */
	private static final String SAMPLE_BODY_PROPERTY = "body";

	private static final ObjectMapper JSON = new ObjectMapper();

	private InvokerFormatFiles() {
	}

	/**
	 * XSD 1.0 cannot give child elements in any order with a count, so the XSD file is less strict than the check: an
	 * element with child elements of which none repeats has them in any order, with their counts; an element with a
	 * repeating child element has its child elements in any order and any number.
	 *
	 * @param format the description of the format
	 * @return the text of the XSD file of the XML form
	 */
	static String xsd(InvokerFormat format) {
		StringBuilder xsd = new StringBuilder();
		xsd.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
		xsd.append("<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\">\n");
		xsd.append("  <xs:element name=\"").append(format.rootElement().name()).append("\" type=\"")
			.append(typeOf(format, format.rootElement())).append("\"/>\n");
		for (Element element : format.elements()) {
			if (!element.isTextOnly()) {
				complexType(xsd, format, element);
			}
		}
		return xsd.append("</xs:schema>\n").toString();
	}

	private static void complexType(StringBuilder xsd, InvokerFormat format, Element element) {
		boolean hasText = element.text() != InvokerFormat.TextKind.NONE;
		xsd.append("  <xs:complexType name=\"").append(typeName(definitionName(format, element))).append('"');
		if (hasText && !element.children().isEmpty()) {
			xsd.append(" mixed=\"true\"");
		}
		xsd.append(">\n");
		if (hasText && element.children().isEmpty()) {
			xsd.append("    <xs:simpleContent>\n      <xs:extension base=\"xs:string\">\n");
			attributes(xsd, element, "        ");
			xsd.append("      </xs:extension>\n    </xs:simpleContent>\n");
		}
		else {
			children(xsd, format, element);
			attributes(xsd, element, "    ");
		}
		xsd.append("  </xs:complexType>\n");
	}

	private static void children(StringBuilder xsd, InvokerFormat format, Element element) {
		if (element.children().isEmpty()) {
			return;
		}
		boolean repeats = element.children().stream().anyMatch(child -> child.max() > 1);
		if (element.isList()) {
			xsd.append("    <xs:sequence>\n");
			Child child = element.children().get(0);
			String max = child.max() == InvokerFormat.UNBOUNDED ? "unbounded" : String.valueOf(child.max());
			childElement(xsd, format, element, child, "      ",
					" minOccurs=\"" + child.min() + "\" maxOccurs=\"" + max + "\"");
			xsd.append("    </xs:sequence>\n");
		}
		else if (repeats || element.text() != InvokerFormat.TextKind.NONE) {
			xsd.append("    <xs:choice minOccurs=\"0\" maxOccurs=\"unbounded\">\n");
			for (Child child : element.children()) {
				childElement(xsd, format, element, child, "      ", "");
			}
			xsd.append("    </xs:choice>\n");
		}
		else {
			xsd.append("    <xs:all>\n");
			for (Child child : element.children()) {
				childElement(xsd, format, element, child, "      ", child.min() == 0 ? " minOccurs=\"0\"" : "");
			}
			xsd.append("    </xs:all>\n");
		}
	}

	private static void childElement(StringBuilder xsd, InvokerFormat format, Element parent, Child child,
			String indent, String occurs) {
		xsd.append(indent).append("<xs:element name=\"").append(child.element()).append("\" type=\"")
			.append(typeOf(format, childDescription(format, parent, child))).append('"').append(occurs)
			.append("/>\n");
	}

	private static void attributes(StringBuilder xsd, Element element, String indent) {
		for (Attribute attribute : element.attributes()) {
			xsd.append(indent).append("<xs:attribute name=\"").append(attribute.name()).append('"');
			if (attribute.mandatory()) {
				xsd.append(" use=\"required\"");
			}
			String base = switch (attribute.kind()) {
				case TEXT -> "xs:string";
				case BOOLEAN -> "xs:boolean";
				case INTEGER -> attribute.values().isEmpty() ? "xs:nonNegativeInteger" : "xs:integer";
				case CHOICE, FORMAT, INTEGER_OR_TEXT -> "xs:string";
			};
			boolean listed = !attribute.values().isEmpty();
			if (!listed) {
				xsd.append(" type=\"").append(base).append("\"/>\n");
				continue;
			}
			xsd.append(">\n").append(indent).append("  <xs:simpleType>\n").append(indent)
				.append("    <xs:restriction base=\"").append(base).append("\">\n");
			for (String value : attribute.values()) {
				xsd.append(indent).append("      <xs:enumeration value=\"").append(value).append("\"/>\n");
			}
			xsd.append(indent).append("    </xs:restriction>\n").append(indent).append("  </xs:simpleType>\n")
				.append(indent).append("</xs:attribute>\n");
		}
	}

	/** An element with only a text has the type of a text; each other element has its own complex type. */
	private static String typeOf(InvokerFormat format, Element element) {
		return element.isTextOnly() ? "xs:string" : typeName(definitionName(format, element));
	}

	private static String typeName(String definitionName) {
		return definitionName + "Type";
	}

	/** @return the description of the child element at its place in the parent element */
	private static Element childDescription(InvokerFormat format, Element parent, Child child) {
		return format.element(parent.name(), child.element()).orElseThrow();
	}

	/**
	 * @return the name of the element when the description is the description of its name; else the name of the parent
	 *         that gives the description to its child, followed by the name of the element with an upper-case first
	 *         letter
	 */
	private static String definitionName(InvokerFormat format, Element element) {
		if (format.element(element.name()).filter(element::equals).isPresent()) {
			return element.name();
		}
		for (Element parent : format.elements()) {
			if (parent.child(element.name()).isPresent()
					&& format.element(parent.name(), element.name()).filter(element::equals).isPresent()) {
				return parent.name() + Character.toUpperCase(element.name().charAt(0)) + element.name().substring(1);
			}
		}
		throw new IllegalStateException("The format has no place for the element " + element.name() + ".");
	}

	/**
	 * Each element that becomes a JSON object has a definition in {@code $defs}, by its definition name. A list
	 * element becomes an array, with at least 1 element when the list element needs at least 1 child, and with the
	 * largest number of elements when the list element has one. An element with only a text becomes a text, and the
	 * element {@code body} becomes the property {@code schema}. Directly after it, the read-only property {@code body}
	 * holds the sample body that the check makes from the fields: a client reads it and never sends it, and the invoker
	 * model has no component for it.
	 *
	 * @param format the description of the format
	 * @return the text of the JSON schema of the JSON form, in the dialect 2020-12
	 */
	static String jsonSchema(InvokerFormat format) {
		ObjectNode schema = JSON.createObjectNode();
		schema.put("$schema", JSON_SCHEMA_DIALECT);
		schema.put("$ref", "#/$defs/" + definitionName(format, format.rootElement()));
		ObjectNode definitions = schema.putObject("$defs");
		for (Element element : format.elements()) {
			if (isObject(element)) {
				definitions.set(definitionName(format, element), definition(format, element));
			}
		}
		DefaultPrettyPrinter printer = new DefaultPrettyPrinter(
				Separators.createDefaultInstance().withObjectFieldValueSpacing(Separators.Spacing.AFTER));
		printer.indentObjectsWith(new DefaultIndenter("  ", "\n"));
		try {
			return JSON.writer(printer).writeValueAsString(schema) + "\n";
		}
		catch (JsonProcessingException ex) {
			throw new IllegalStateException("The JSON schema cannot be written.", ex);
		}
	}

	private static boolean isObject(Element element) {
		return !element.isList() && !element.isTextOnly();
	}

	private static ObjectNode definition(InvokerFormat format, Element element) {
		ObjectNode properties = JSON.createObjectNode();
		List<String> required = new ArrayList<>();
		for (Attribute attribute : element.attributes()) {
			properties.set(attribute.name(), attributeSchema(attribute));
			if (attribute.mandatory()) {
				required.add(attribute.name());
			}
		}
		for (Child child : element.children()) {
			Element childElement = childDescription(format, element, child);
			String property = propertyName(childElement, child);
			properties.set(property, childSchema(format, childElement, child));
			if (BODY_ELEMENT.equals(child.element())) {
				properties.set(SAMPLE_BODY_PROPERTY, readOnly());
			}
			if (child.min() > 0) {
				required.add(property);
			}
			if (childElement.isList()) {
				for (Attribute attribute : childElement.attributes()) {
					properties.set(attribute.name(), attributeSchema(attribute));
				}
			}
		}
		if (element.text() != InvokerFormat.TextKind.NONE) {
			properties.set("value", valueSchema(element));
		}
		ObjectNode definition = JSON.createObjectNode();
		definition.put("type", "object");
		definition.set("properties", properties);
		if (!required.isEmpty()) {
			definition.set("required", array(required));
		}
		definition.put("additionalProperties", false);
		return definition;
	}

	private static String propertyName(Element childElement, Child child) {
		if (childElement.isList() || childElement.isTextOnly()) {
			return child.element();
		}
		if (child.max() > 1) {
			return child.element() + "s";
		}
		return BODY_ELEMENT.equals(child.element()) ? "schema" : child.element();
	}

	/** A value without a type, because a sample body is an object or an array; only the check writes it. */
	private static ObjectNode readOnly() {
		ObjectNode schema = JSON.createObjectNode();
		schema.put("readOnly", true);
		return schema;
	}

	private static ObjectNode childSchema(InvokerFormat format, Element childElement, Child child) {
		if (childElement.isTextOnly()) {
			return textSchema(childElement);
		}
		ObjectNode reference = JSON.createObjectNode();
		if (childElement.isList()) {
			Child listChild = childElement.children().get(0);
			Element item = childDescription(format, childElement, listChild);
			reference.put("type", "array");
			reference.set("items", item.isTextOnly() ? textSchema(item) : referenceTo(format, item));
			if (listChild.min() > 0) {
				reference.put("minItems", listChild.min());
			}
			if (listChild.max() != InvokerFormat.UNBOUNDED) {
				reference.put("maxItems", listChild.max());
			}
		}
		else if (child.max() > 1) {
			reference.put("type", "array");
			reference.set("items", referenceTo(format, childElement));
		}
		else {
			return referenceTo(format, childElement);
		}
		return reference;
	}

	private static ObjectNode referenceTo(InvokerFormat format, Element element) {
		ObjectNode reference = JSON.createObjectNode();
		reference.put("$ref", "#/$defs/" + definitionName(format, element));
		return reference;
	}

	private static ObjectNode textSchema(Element element) {
		ObjectNode text = JSON.createObjectNode();
		text.put("type", "string");
		if (element.text() == InvokerFormat.TextKind.NAME) {
			text.put("minLength", InvokerFormat.NAME_MIN_LENGTH);
			text.put("maxLength", InvokerFormat.NAME_MAX_LENGTH);
		}
		return text;
	}

	private static ObjectNode valueSchema(Element element) {
		ObjectNode value = JSON.createObjectNode();
		if (element.text() == InvokerFormat.TextKind.TYPED) {
			value.set("type", array(List.of("string", "number", "boolean")));
		}
		else {
			value.put("type", "string");
		}
		return value;
	}

	private static ObjectNode attributeSchema(Attribute attribute) {
		ObjectNode schema = JSON.createObjectNode();
		switch (attribute.kind()) {
			case TEXT -> schema.put("type", "string");
			case BOOLEAN -> schema.put("type", "boolean");
			case INTEGER -> {
				schema.put("type", "integer");
				if (attribute.values().isEmpty()) {
					schema.put("minimum", 0);
					schema.put("maximum", Integer.MAX_VALUE);
				}
				else {
					ArrayNode values = schema.putArray("enum");
					attribute.values().forEach(value -> values.add(Integer.parseInt(value)));
				}
			}
			case CHOICE, FORMAT -> {
				schema.put("type", "string");
				schema.set("enum", array(attribute.values()));
			}
			case INTEGER_OR_TEXT -> schema.set("type", array(List.of("integer", "string")));
		}
		return schema;
	}

	private static ArrayNode array(List<String> texts) {
		ArrayNode array = JSON.createArrayNode();
		texts.forEach(array::add);
		return array;
	}

}
