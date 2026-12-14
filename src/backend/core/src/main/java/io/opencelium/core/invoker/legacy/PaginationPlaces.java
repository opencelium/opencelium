package io.opencelium.core.invoker.legacy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The places of the placeholders of an old pagination in a converted request. An old request has a placeholder
 * <code>@{name}</code> where the engine of OpenCelium 5 puts a value of the pagination. A place is a query parameter, a
 * header or a field of the body whose whole default value is that placeholder, so a placeholder in the path of the URL,
 * or inside a longer value, is no place. The converted text of a place is <code>@\{name}</code>, because the converter
 * escapes each opening brace that starts no placeholder of an item, and <code>@{name}</code> when an item has the name.
 * <p>
 * The class gives each place of a name that has a value the default value of that name, and it keeps the first place
 * of the name that the paging kind needs, in the order of the request: the target. A query parameter gives the target
 * {@code param}, a header gives {@code header}, and a field gives {@code field} with the names of its parent fields
 * before it and a {@code .} between them. Only a field that the pagination can address is a place: a field with a name
 * and without an index, below the body or below such fields. The walk keeps the chain of the names of the parent
 * fields, and it writes the dotted name of the target field once, when the pagination asks for the target, because a
 * name has no limit of length and a body can have many fields below a field with a long name.
 * <p>
 * Each default value counts against the size limit of the conversion with its bytes, which the old pagination
 * computes once. The class changes no place and walks no element after the count passed the limit, because the
 * conversion is too large then, and a file can have many places for 1 long text.
 * <p>
 * A converted element does not change: the class gives a copy of each element that has a place below it, and the
 * element itself when it has none. The copy has the number 0 among the start tags, because the conversion numbers the
 * whole tree at its end. A rewrite makes 1 object for 1 request: it holds the names that have a place, and the first
 * place of the target.
 */
final class PaginationPlaces {

	private static final String PARAMS = "params";

	private static final String PARAM = "param";

	private static final String HEADERS = "headers";

	private static final String BODY = "body";

	private static final String FIELD = "field";

	private static final String NAME = "name";

	private static final String PARAM_TARGET = "param";

	private static final String HEADER_TARGET = "header";

	private static final String FIELD_TARGET = "field";

	private static final String QUERY = "query";

	private static final String ESCAPED_PREFIX = "@\\{";

	private static final String PLAIN_PREFIX = "@{";

	private static final char CLOSE = '}';

	private final Map<String, OldPagination.DefaultValue> values;

	private final String targetPlaceholder;

	private final SizeLimit limit;

	private final Set<String> found = new HashSet<>();

	private String targetAttribute;

	private String targetName;

	private FieldPath targetFields;

	/**
	 * @param values            the default value of the place of each placeholder name; a map that nobody changes
	 * @param targetPlaceholder the name of the placeholder whose first place is the target of the pagination; {@code null}
	 *                          when the pagination needs no target
	 * @param limit             the count of the bytes that the conversion adds to the XML form
	 */
	PaginationPlaces(Map<String, OldPagination.DefaultValue> values, String targetPlaceholder, SizeLimit limit) {
		this.values = values;
		this.targetPlaceholder = targetPlaceholder;
		this.limit = limit;
	}

	/**
	 * Gives each place of a placeholder that has a value its default value.
	 *
	 * @param request the converted element {@code request}
	 * @return the request with the default values; the request itself when it has no place
	 */
	XmlElement rewrite(XmlElement request) {
		if (values.isEmpty()) {
			return request;
		}
		return withChildren(request, child -> switch (child.name()) {
			case PARAMS -> withChildren(child, this::parameter);
			case HEADERS -> withChildren(child, header -> place(header, HEADER_TARGET, header.attribute(NAME), null));
			case BODY -> withChildren(child, field -> field(field, null));
			default -> child;
		});
	}

	/** @return {@code true} when the request had a place for the placeholder with the name */
	boolean has(String name) {
		return found.contains(name);
	}

	/**
	 * @return the first place of the placeholder that the paging kind needs, in the order of the request; {@code null}
	 *         when the request has no such place, and when the pagination needs no target
	 */
	Target target() {
		if (targetAttribute == null) {
			return null;
		}
		return new Target(targetAttribute, targetFields == null ? targetName : targetFields.dotted());
	}

	private XmlElement parameter(XmlElement parameter) {
		return QUERY.equals(parameter.attribute("in"))
				? place(parameter, PARAM_TARGET, parameter.attribute(NAME), null) : parameter;
	}

	/** @param parent the names of the parent fields; {@code null} for a top-level field */
	private XmlElement field(XmlElement field, FieldPath parent) {
		String name = field.attribute(NAME);
		if (limit.passed() || !field.name().equals(FIELD) || name == null
				|| field.attribute(InvokerFormat.INDEX_ATTRIBUTE) != null) {
			return field;
		}
		FieldPath path = new FieldPath(parent, name);
		return withChildren(place(field, FIELD_TARGET, null, path), child -> field(child, path));
	}

	/**
	 * @param target the attribute of the pagination that names a place of this kind
	 * @param name   the name of the parameter or the header; {@code null} for a field
	 * @param fields the names of the field and of its parent fields; {@code null} for a parameter and a header
	 * @return the element with its default value when its text is a placeholder that has a value, else the element
	 */
	private XmlElement place(XmlElement element, String target, String name, FieldPath fields) {
		if (limit.passed()) {
			return element;
		}
		String placeholder = placeholder(element.text());
		OldPagination.DefaultValue value = placeholder == null ? null : values.get(placeholder);
		if (value == null || !limit.add(value.bytes())) {
			return element;
		}
		found.add(placeholder);
		if (targetAttribute == null && placeholder.equals(targetPlaceholder)) {
			targetAttribute = target;
			targetName = name;
			targetFields = fields;
		}
		return new ElementBuilder(element.name(), element.line()).attributesOf(element, UnaryOperator.identity())
			.text(value.text())
			.children(element.children())
			.build();
	}

	/**
	 * @return the element with each child element that {@code rewrite} changes; the element itself when it changes none,
	 *         so a body with many fields and 1 place costs 1 copy of the list of its fields. The walk stops when the
	 *         count of the size limit passed the limit.
	 */
	private XmlElement withChildren(XmlElement element, UnaryOperator<XmlElement> rewrite) {
		List<XmlElement> children = element.children();
		List<XmlElement> rewritten = null;
		for (int i = 0; i < children.size() && !limit.passed(); i++) {
			XmlElement changed = rewrite.apply(children.get(i));
			if (changed != children.get(i)) {
				rewritten = rewritten == null ? new ArrayList<>(children) : rewritten;
				rewritten.set(i, changed);
			}
		}
		return rewritten == null ? element
				: new ElementBuilder(element.name(), element.line()).attributesOf(element, UnaryOperator.identity())
					.text(element.text())
					.children(rewritten)
					.build();
	}

	/** @return the name of the placeholder when the whole text is <code>@{name}</code>; else {@code null} */
	private static String placeholder(String text) {
		int open = text.startsWith(ESCAPED_PREFIX) ? ESCAPED_PREFIX.length() - 1
				: text.startsWith(PLAIN_PREFIX) ? PLAIN_PREFIX.length() - 1 : -1;
		if (open < 0 || text.length() < open + 3 || text.charAt(text.length() - 1) != CLOSE) {
			return null;
		}
		for (int i = open + 1; i < text.length() - 1; i++) {
			if (text.charAt(i) == '{' || text.charAt(i) == CLOSE) {
				return null;
			}
		}
		return text.substring(open + 1, text.length() - 1);
	}

	/**
	 * The names of a field and of its parent fields, from the body down. Each field of a walk makes 1 small node, and the
	 * dotted name, whose length is the sum of the names, is written for the target only.
	 *
	 * @param parent the names of the parent fields; {@code null} for a top-level field
	 * @param name   the name of the field
	 */
	private record FieldPath(FieldPath parent, String name) {

		/** @return the names from the body down to the field, with a {@code .} between them */
		String dotted() {
			Deque<String> names = new ArrayDeque<>();
			for (FieldPath path = this; path != null; path = path.parent) {
				names.push(path.name);
			}
			return String.join(".", names);
		}

	}

	/**
	 * The place of a pagination target in a converted request.
	 *
	 * @param attribute the attribute of the pagination that names the place: {@code param}, {@code header} or
	 *                  {@code field}
	 * @param name      the value of that attribute
	 */
	record Target(String attribute, String name) {

	}

}
