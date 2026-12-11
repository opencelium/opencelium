package io.opencelium.core.invoker.json;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;

/**
 * The JSONPath of a part of the JSON form of an invoker, from the element path of the part in the XPath form that the
 * check result gives. An error of a change names the part of the JSON form that the HTTP client sent, so the error
 * response gives this path and no line number.
 * <p>
 * The path follows the rules of {@link JsonFields}: an attribute is a field of the object of its element, except for the
 * attribute of a list element, which is a field of the object of the parent. A position in the element path, from 1,
 * becomes an array index from 0. The element path of a missing element has no position, so its JSONPath names the field
 * or the array. The element path of an unknown element or attribute becomes the field with its name, also below an
 * unknown element, because the check says nothing about the parts of an element that the format does not know. The
 * name of an unknown element is the key of its field behind a marker, as {@link JsonFields#unknownName} gives it, and
 * the path has the key itself. A field name that is no plain name, which only an unknown field can have, is written in
 * brackets, so that the path stays 1 path. The class never fails for an element path of a check result.
 */
final class JsonPaths {

	/** A segment of an element path with the position of the element, for example {@code operation[2]}. */
	private static final Pattern POSITION = Pattern.compile("(.+)\\[([0-9]{1,9})]");

	private static final Pattern PLAIN_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

	private JsonPaths() {
	}

	/**
	 * @param format      the description of the format of the invoker
	 * @param elementPath the element path of a part, for example {@code /invoker/operations/operation[2]/@id}
	 * @return the JSONPath of the part in the JSON form, with array indexes from 0, for example
	 *         {@code $.operations[1].id}
	 */
	static String of(InvokerFormat format, String elementPath) {
		String[] segments = elementPath.split("/", -1);
		String content = "$";
		String attributes = "$";
		Element element = format.rootElement();
		for (int i = 2; i < segments.length; i++) {
			if (segments[i].startsWith("@")) {
				return attributes + field(segments[i].substring(1));
			}
			Matcher position = POSITION.matcher(segments[i]);
			String name = position.matches() ? position.group(1) : segments[i];
			int number = position.matches() ? Integer.parseInt(position.group(2)) : 0;
			Optional<Child> permitted = element == null ? Optional.empty() : element.child(name);
			if (permitted.isEmpty()) {
				content = content + field(JsonFields.keyOf(name));
				attributes = content;
				element = null;
			}
			else if (JsonFields.isList(element)) {
				content = content + index(number);
				attributes = content;
				element = format.element(element.name(), name).orElseThrow();
			}
			else {
				Element child = format.element(element.name(), name).orElseThrow();
				if (JsonFields.isList(child)) {
					attributes = content;
					content = content + field(name);
				}
				else {
					boolean array = permitted.get().max() > 1 && !JsonFields.isTextOnly(child);
					content = content + field(JsonFields.propertyName(child, permitted.get()))
							+ (array ? index(number) : "");
					attributes = content;
				}
				element = child;
			}
		}
		return content;
	}

	/** @return the array index for the position, from 1, of an element; nothing for a missing element */
	private static String index(int position) {
		return position > 0 ? "[" + (position - 1) + "]" : "";
	}

	private static String field(String name) {
		if (PLAIN_NAME.matcher(name).matches()) {
			return "." + name;
		}
		return "['" + name.replace("\\", "\\\\").replace("'", "\\'") + "']";
	}

}
