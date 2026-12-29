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

	PaginationPlaces(Map<String, OldPagination.DefaultValue> values, String targetPlaceholder, SizeLimit limit) {
		this.values = values;
		this.targetPlaceholder = targetPlaceholder;
		this.limit = limit;
	}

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

	boolean has(String name) {
		return found.contains(name);
	}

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

	private XmlElement field(XmlElement field, FieldPath parent) {
		String name = field.attribute(NAME);
		if (limit.passed() || !field.name().equals(FIELD) || name == null
				|| field.attribute(InvokerFormat.INDEX_ATTRIBUTE) != null) {
			return field;
		}
		FieldPath path = new FieldPath(parent, name);
		return withChildren(place(field, FIELD_TARGET, null, path), child -> field(child, path));
	}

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

	/**
	 * The conversion of the request has already escaped the brace of the old <code>@{name}</code>, except when an item
	 * has the name.
	 */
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
	 * Writes the dotted name for the target only: a name has no limit of length, and a body can have many fields below
	 * a field with a long name.
	 */
	private record FieldPath(FieldPath parent, String name) {

		String dotted() {
			Deque<String> names = new ArrayDeque<>();
			for (FieldPath path = this; path != null; path = path.parent) {
				names.push(path.name);
			}
			return String.join(".", names);
		}

	}

	record Target(String attribute, String name) {

	}

}
