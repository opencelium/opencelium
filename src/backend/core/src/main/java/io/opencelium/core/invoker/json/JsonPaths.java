package io.opencelium.core.invoker.json;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;

final class JsonPaths {

	private static final Pattern POSITION = Pattern.compile("(.+)\\[([0-9]{1,9})]");

	private static final Pattern PLAIN_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

	private JsonPaths() {
	}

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
