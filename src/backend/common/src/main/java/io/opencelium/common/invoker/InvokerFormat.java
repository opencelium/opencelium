package io.opencelium.common.invoker;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The XSD file and the JSON schema in the resources must agree with this description. The test code makes their texts
 * from it.
 */
public final class InvokerFormat {

	public static final String VERSION_ATTRIBUTE = "formatVersion";

	public static final String TYPE_ATTRIBUTE = "type";

	public static final String FORMAT_ATTRIBUTE = "format";

	public static final String INDEX_ATTRIBUTE = "index";

	public static final int NAME_MIN_LENGTH = 1;

	public static final int NAME_MAX_LENGTH = 100;

	static final int UNBOUNDED = Integer.MAX_VALUE;

	private static final int MAX_REFUSAL_RULES = 10;

	private static final InvokerFormat VERSION_1 = describeVersion1();

	private final String root;

	private final Map<Place, Element> elements;

	private InvokerFormat(String root, Map<Place, Element> elements) {
		this.root = root;
		this.elements = Collections.unmodifiableMap(new LinkedHashMap<>(elements));
	}

	public static InvokerFormat version1() {
		return VERSION_1;
	}

	public Element rootElement() {
		return elements.get(Place.byName(root));
	}

	/**
	 * Not for a child element: its parent can have another description for it, which only
	 * {@link #element(String, String)} gives.
	 */
	public Optional<Element> element(String name) {
		return Optional.ofNullable(elements.get(Place.byName(name)));
	}

	public Optional<Element> element(String parentName, String name) {
		Element own = elements.get(new Place(parentName, name));
		return own == null ? element(name) : Optional.of(own);
	}

	List<Element> elements() {
		return List.copyOf(elements.values());
	}

	Map<String, Class<? extends Record>> models() {
		return Map.ofEntries(Map.entry("invoker", Invoker.class), Map.entry("item", ConfigItem.class),
				Map.entry("operation", Operation.class), Map.entry("authenticationOperation", Operation.class),
				Map.entry("request", Request.class), Map.entry("param", Parameter.class),
				Map.entry("header", Header.class), Map.entry("body", Body.class), Map.entry("field", Field.class),
				Map.entry("items", Items.class), Map.entry("pagination", Pagination.class),
				Map.entry("response", Response.class), Map.entry("errorIf", ErrorCondition.class),
				Map.entry("tooManyRequestsResponse", RefusalRule.class));
	}

	private static InvokerFormat describeVersion1() {
		Map<Place, Element> elements = new LinkedHashMap<>();
		add(elements, "invoker", TextKind.NONE, List.of(integer(VERSION_ATTRIBUTE, List.of("1"))),
				List.of(one("name"), optional("description"), optional("hint"), optional("license"), optional("tags"),
						one("config"), optional("authentication"), optional("tooManyRequests"), one("operations")));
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
		add(elements, "tooManyRequests", TextKind.NONE, List.of(),
				List.of(new Child("response", 1, MAX_REFUSAL_RULES)));
		addOwn(elements, "tooManyRequests", "response", TextKind.NONE,
				List.of(text("status", true), text("contains")), List.of());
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

	private record Place(String parent, String name) {

		static Place byName(String name) {
			return new Place(null, name);
		}

	}

	public enum AttributeKind {

		TEXT,

		BOOLEAN,

		INTEGER,

		CHOICE,

		FORMAT,

		INTEGER_OR_TEXT

	}

	public enum TextKind {

		NONE,

		FREE,

		NAME,

		TYPED

	}

	public enum Uniqueness {

		NONE,

		EXACT,

		IGNORING_CASE,

		EXACT_WITHOUT_INDEX

	}

	public record Attribute(String name, AttributeKind kind, boolean mandatory, List<String> values,
			Uniqueness uniqueness) {

		public Attribute {
			values = List.copyOf(values);
		}

	}

	public record Child(String element, int min, int max) {

	}

	public record Element(String name, TextKind text, List<Attribute> attributes, List<Child> children) {

		public Element {
			attributes = List.copyOf(attributes);
			children = List.copyOf(children);
		}

		public Optional<Attribute> attribute(String attributeName) {
			return attributes.stream().filter(attribute -> attribute.name().equals(attributeName)).findFirst();
		}

		public Optional<Child> child(String elementName) {
			return children.stream().filter(child -> child.element().equals(elementName)).findFirst();
		}

		boolean isList() {
			return text == TextKind.NONE && children.size() == 1 && children.get(0).max() > 1;
		}

		boolean isTextOnly() {
			return text != TextKind.NONE && attributes.isEmpty() && children.isEmpty();
		}

	}

}
