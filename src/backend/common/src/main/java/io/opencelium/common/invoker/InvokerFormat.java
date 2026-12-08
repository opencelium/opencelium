package io.opencelium.common.invoker;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The description of the invoker format: each element with its attributes, their types and fixed lists, its child
 * elements with their counts, and its text. It is the 1 source of the structure of an invoker file: the check of a
 * file examines the structure with it, and the XSD file and the JSON schema of the format are derived from it.
 * <p>
 * The child elements of an element can be in any order, and its attributes too. An element is known by its name, so 1
 * name has 1 description at each place where it occurs. The 1 exception is a child element that its parent describes
 * on its own, as {@link #element(String, String)} says: the operation in the element {@code authentication} has an
 * optional name and no pagination, and the operation in the element {@code operations} has a mandatory name and an
 * optional pagination.
 */
public final class InvokerFormat {

	/** The attribute of the root element that gives the version of the format. */
	public static final String VERSION_ATTRIBUTE = "formatVersion";

	/** The attribute that gives the type of a value. */
	public static final String TYPE_ATTRIBUTE = "type";

	/** The attribute that gives the format of a value. The format belongs to the type that the element gives. */
	public static final String FORMAT_ATTRIBUTE = "format";

	/** The attribute of a field that gives its place among the elements of an array, in place of a name. */
	public static final String INDEX_ATTRIBUTE = "index";

	/** The smallest number of characters in a text of the kind {@link TextKind#NAME}. */
	public static final int NAME_MIN_LENGTH = 1;

	/** The largest number of characters in a text of the kind {@link TextKind#NAME}. */
	public static final int NAME_MAX_LENGTH = 100;

	/** The largest count of a child element that the format does not limit. */
	static final int UNBOUNDED = Integer.MAX_VALUE;

	private static final InvokerFormat VERSION_1 = describeVersion1();

	private final String root;

	private final Map<Place, Element> elements;

	private InvokerFormat(String root, Map<Place, Element> elements) {
		this.root = root;
		this.elements = Collections.unmodifiableMap(new LinkedHashMap<>(elements));
	}

	/** @return the description of the version 1 of the format, the value 1 of the attribute {@code formatVersion} */
	public static InvokerFormat version1() {
		return VERSION_1;
	}

	/** @return the root element of a file */
	public Element rootElement() {
		return elements.get(Place.byName(root));
	}

	/**
	 * @param name the name of an element
	 * @return the description of the element by its name, which a parent element can replace for its own child with
	 *         the same name, as {@link #element(String, String)} says; empty when the format has no such element
	 */
	public Optional<Element> element(String name) {
		return Optional.ofNullable(elements.get(Place.byName(name)));
	}

	/**
	 * A parent element can give its own description to a child element, for example the operation in the element
	 * {@code authentication}, whose name is optional and which has no pagination. Each other child element has the
	 * description of its name.
	 *
	 * @param parentName the name of the parent element
	 * @param name       the name of the child element
	 * @return the description of the child element with the name in the parent element; empty when the format has no
	 *         such element
	 */
	public Optional<Element> element(String parentName, String name) {
		Element own = elements.get(new Place(parentName, name));
		return own == null ? element(name) : Optional.of(own);
	}

	/**
	 * @return each description of the format, in the order of the description, the root element first. The list has
	 *         the description of each name, and the own description that a parent element gives to a child
	 */
	List<Element> elements() {
		return List.copyOf(elements.values());
	}

	/**
	 * A list element becomes an array and an element with only a text becomes a text in the JSON form, so only the
	 * other elements have a record.
	 *
	 * @return the record of the invoker model of each description that becomes a JSON object, by the name of the
	 *         element; for an own description of a child element, by the name of the parent followed by the name of the
	 *         child with an upper-case first letter, as the definitions of the JSON schema are named
	 */
	Map<String, Class<? extends Record>> models() {
		return Map.ofEntries(Map.entry("invoker", Invoker.class), Map.entry("item", ConfigItem.class),
				Map.entry("operation", Operation.class), Map.entry("authenticationOperation", Operation.class),
				Map.entry("request", Request.class), Map.entry("param", Parameter.class),
				Map.entry("header", Header.class), Map.entry("body", Body.class), Map.entry("field", Field.class),
				Map.entry("items", Items.class), Map.entry("pagination", Pagination.class),
				Map.entry("response", Response.class), Map.entry("errorIf", ErrorCondition.class));
	}

	private static InvokerFormat describeVersion1() {
		Map<Place, Element> elements = new LinkedHashMap<>();
		add(elements, "invoker", TextKind.NONE, List.of(integer(VERSION_ATTRIBUTE, List.of("1"))),
				List.of(one("name"), optional("description"), optional("hint"), optional("license"), optional("tags"),
						one("config"), optional("authentication"), one("operations")));
		add(elements, "name", TextKind.NAME, List.of(), List.of());
		add(elements, "description", TextKind.FREE, List.of(), List.of());
		add(elements, "hint", TextKind.FREE, List.of(), List.of());
		add(elements, "license", TextKind.FREE, List.of(), List.of());
		add(elements, "tags", TextKind.NONE, List.of(), List.of(many("tag")));
		add(elements, "tag", TextKind.FREE, List.of(), List.of());
		add(elements, "config", TextKind.NONE, List.of(), List.of(many("item")));
		add(elements, "item", TextKind.FREE,
				List.of(key("name", Uniqueness.EXACT),
						choice("access", true, List.of("public", "protected", "private")), flag("required"),
						choice("encode", false, List.of("base64")), integerOrText("lifetime")),
				List.of());
		add(elements, "authentication", TextKind.NONE, List.of(), List.of(oneOrMore("operation")));
		addOwn(elements, "authentication", "operation", TextKind.NONE,
				List.of(key("id", Uniqueness.EXACT), text("name")),
				List.of(optional("description"), one("request"), one("responses")));
		add(elements, "operations", TextKind.NONE, List.of(text("test")), List.of(many("operation")));
		add(elements, "operation", TextKind.NONE, List.of(key("id", Uniqueness.EXACT), text("name", true)),
				List.of(optional("description"), one("request"), optional("pagination"), one("responses")));
		add(elements, "pagination", TextKind.NONE,
				List.of(choice("kind", true, List.of("offset", "page", "cursor", "link")), text("param"),
						text("header"), text("field"), text("next"), text("items", true), text("total"),
						text("more")),
				List.of());
		add(elements, "request", TextKind.NONE,
				List.of(choice("method", true,
						List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")), text("url", true)),
				List.of(optional("params"), optional("headers"), optional("body")));
		add(elements, "params", TextKind.NONE, List.of(), List.of(many("param")));
		add(elements, "param", TextKind.TYPED,
				List.of(key("name", Uniqueness.EXACT), choice("in", true, List.of("path", "query")), type(), format(),
						flag("required"),
						choice("style", false, List.of("matrix", "label", "form", "simple", "spaceDelimited",
								"pipeDelimited", "deepObject")),
						flag("explode")),
				List.of(optional("items")));
		add(elements, "headers", TextKind.NONE, List.of(), List.of(many("header")));
		add(elements, "header", TextKind.FREE, List.of(key("name", Uniqueness.IGNORING_CASE), flag("required")),
				List.of());
		add(elements, "body", TextKind.NONE,
				List.of(text("contentType", true), choice("type", false, List.of("object", "array")), flag("graphql")),
				List.of(many("field"), optional("items")));
		add(elements, "field", TextKind.TYPED,
				List.of(new Attribute("name", AttributeKind.TEXT, false, List.of(), Uniqueness.EXACT_WITHOUT_INDEX),
						new Attribute(INDEX_ATTRIBUTE, AttributeKind.INTEGER, false, List.of(), Uniqueness.NONE),
						type(), format(), flag("required"), flag("nullable")),
				List.of(many("field"), optional("items")));
		add(elements, "items", TextKind.NONE, List.of(type(), format(), flag("nullable")),
				List.of(many("field"), optional("items")));
		add(elements, "responses", TextKind.NONE, List.of(), List.of(many("response")));
		add(elements, "response", TextKind.NONE, List.of(key("status", Uniqueness.EXACT)),
				List.of(optional("headers"), optional("body"), many("errorIf")));
		add(elements, "errorIf", TextKind.NONE,
				List.of(text("path"), flag("exists"), text("equals"), text("contains")), List.of());
		return new InvokerFormat("invoker", elements);
	}

	private static void add(Map<Place, Element> elements, String name, TextKind text, List<Attribute> attributes,
			List<Child> children) {
		elements.put(Place.byName(name), new Element(name, text, attributes, children));
	}

	/** The description that a parent element gives to a child element, in place of the description of its name. */
	private static void addOwn(Map<Place, Element> elements, String parentName, String name, TextKind text,
			List<Attribute> attributes, List<Child> children) {
		elements.put(new Place(parentName, name), new Element(name, text, attributes, children));
	}

	private static Child one(String element) {
		return new Child(element, 1, 1);
	}

	private static Child optional(String element) {
		return new Child(element, 0, 1);
	}

	private static Child many(String element) {
		return new Child(element, 0, UNBOUNDED);
	}

	private static Child oneOrMore(String element) {
		return new Child(element, 1, UNBOUNDED);
	}

	private static Attribute text(String name) {
		return text(name, false);
	}

	private static Attribute text(String name, boolean mandatory) {
		return new Attribute(name, AttributeKind.TEXT, mandatory, List.of(), Uniqueness.NONE);
	}

	/** A mandatory text that differs among the sibling elements with the same name. */
	private static Attribute key(String name, Uniqueness uniqueness) {
		return new Attribute(name, AttributeKind.TEXT, true, List.of(), uniqueness);
	}

	private static Attribute flag(String name) {
		return new Attribute(name, AttributeKind.BOOLEAN, false, List.of(), Uniqueness.NONE);
	}

	private static Attribute integer(String name, List<String> values) {
		return new Attribute(name, AttributeKind.INTEGER, true, values, Uniqueness.NONE);
	}

	private static Attribute integerOrText(String name) {
		return new Attribute(name, AttributeKind.INTEGER_OR_TEXT, false, List.of(), Uniqueness.NONE);
	}

	private static Attribute choice(String name, boolean mandatory, List<String> values) {
		return new Attribute(name, AttributeKind.CHOICE, mandatory, values, Uniqueness.NONE);
	}

	private static Attribute type() {
		return choice(TYPE_ATTRIBUTE, false, Arrays.stream(ValueType.values()).map(ValueType::typeName).toList());
	}

	private static Attribute format() {
		return new Attribute(FORMAT_ATTRIBUTE, AttributeKind.FORMAT, false,
				Arrays.stream(ValueFormat.values()).map(ValueFormat::formatName).toList(), Uniqueness.NONE);
	}

	/**
	 * The place of a description in the format: the name of an element, with the name of the parent element when the
	 * parent gives the description to its own child.
	 *
	 * @param parent the name of the parent element; {@code null} for the description of the name of an element
	 * @param name   the name of the element
	 */
	private record Place(String parent, String name) {

		static Place byName(String name) {
			return new Place(null, name);
		}

	}

	/** What the value of an attribute is. */
	public enum AttributeKind {

		/** A text without a limit. */
		TEXT,

		/** {@code true} or {@code false}. */
		BOOLEAN,

		/**
		 * A whole number in the range of {@code int32}, written with digits only: no sign, and no leading zero except
		 * for 0. When the attribute has values, the text must be 1 of them.
		 */
		INTEGER,

		/** 1 of the values of the attribute, in the same case. */
		CHOICE,

		/** The name of a {@link ValueFormat} that belongs to the type of the element, a text when it has none. */
		FORMAT,

		/**
		 * A whole number as for {@link #INTEGER}, or a text without a limit, for example a step reference. The JSON
		 * form gives a whole number as a number and each other text as a text.
		 */
		INTEGER_OR_TEXT

	}

	/** What the text of an element is. */
	public enum TextKind {

		/** No text. In each element, a text of only spaces, tabs and line breaks is no text. */
		NONE,

		/** A text without a limit. */
		FREE,

		/** A text of {@link #NAME_MIN_LENGTH} to {@link #NAME_MAX_LENGTH} characters, without a control character. */
		NAME,

		/** A default value of the type that the attributes of the element give. */
		TYPED

	}

	/** Which sibling elements with the same name must differ in an attribute. */
	public enum Uniqueness {

		/** The values of the attribute can be equal. */
		NONE,

		/** The values of the attribute differ. */
		EXACT,

		/** The values of the attribute differ, and 2 values that differ only in case are equal. */
		IGNORING_CASE,

		/**
		 * The values of the attribute differ, as for {@link #EXACT}, among the sibling elements that have no attribute
		 * {@link InvokerFormat#INDEX_ATTRIBUTE}. An element with an index is not compared: the elements of an array
		 * are told apart by their indexes, and they can have 1 name, for example the repeated elements of an XML array.
		 */
		EXACT_WITHOUT_INDEX

	}

	/**
	 * An attribute of an element.
	 *
	 * @param name       the name of the attribute
	 * @param kind       what the value is
	 * @param mandatory  {@code true} when the element must have the attribute
	 * @param values     the permitted values of a {@link AttributeKind#CHOICE}, of an {@link AttributeKind#INTEGER}
	 *                   with a fixed list, and the names of the formats of a {@link AttributeKind#FORMAT}; else empty
	 * @param uniqueness whether the sibling elements with the same name differ in the value
	 */
	public record Attribute(String name, AttributeKind kind, boolean mandatory, List<String> values,
			Uniqueness uniqueness) {

		public Attribute {
			values = List.copyOf(values);
		}

	}

	/**
	 * A child element that an element permits.
	 *
	 * @param element the name of the child element
	 * @param min     the smallest number of this child, 0 for an optional child
	 * @param max     the largest number of this child, {@link InvokerFormat#UNBOUNDED} for a list
	 */
	public record Child(String element, int min, int max) {

	}

	/**
	 * An element of the format.
	 *
	 * @param name       the name of the element
	 * @param text       what the text of the element is
	 * @param attributes the attributes that the element permits
	 * @param children   the child elements that the element permits
	 */
	public record Element(String name, TextKind text, List<Attribute> attributes, List<Child> children) {

		public Element {
			attributes = List.copyOf(attributes);
			children = List.copyOf(children);
		}

		/**
		 * @param attributeName the name of an attribute
		 * @return the attribute with the name; empty when the element permits no such attribute
		 */
		public Optional<Attribute> attribute(String attributeName) {
			return attributes.stream().filter(attribute -> attribute.name().equals(attributeName)).findFirst();
		}

		/**
		 * @param elementName the name of a child element
		 * @return the child with the name; empty when the element permits no such child
		 */
		public Optional<Child> child(String elementName) {
			return children.stream().filter(child -> child.element().equals(elementName)).findFirst();
		}

		/** @return {@code true} for an element that only holds a list of 1 kind of child, for example the config */
		boolean isList() {
			return text == TextKind.NONE && children.size() == 1 && children.get(0).max() == UNBOUNDED;
		}

		/** @return {@code true} for an element with a text, no attribute and no child element, for example the name */
		boolean isTextOnly() {
			return text != TextKind.NONE && attributes.isEmpty() && children.isEmpty();
		}

	}

}
