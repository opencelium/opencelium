package io.opencelium.core.invoker.json;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;
import io.opencelium.common.invoker.InvokerFormat.TextKind;

final class JsonFields {

	static final String BODY_ELEMENT = "body";

	static final String SCHEMA = "schema";

	/** Not the element {@value #BODY_ELEMENT}, which is the field {@value #SCHEMA} of the JSON form. */
	static final String SAMPLE_BODY = "body";

	static final String UNKNOWN_MARKER = "~";

	private JsonFields() {
	}

	/**
	 * The key can be any text, also the name of an element of the format or a text with {@code /} or {@code [3]}. The
	 * marker, which no name of the format has, and the URL form keep such a key apart from the elements and the element
	 * path correct.
	 */
	static String unknownName(String key) {
		return UNKNOWN_MARKER + URLEncoder.encode(key, StandardCharsets.UTF_8);
	}

	static String keyOf(String name) {
		if (!name.startsWith(UNKNOWN_MARKER)) {
			return name;
		}
		try {
			return URLDecoder.decode(name.substring(UNKNOWN_MARKER.length()), StandardCharsets.UTF_8);
		}
		catch (IllegalArgumentException notAnUnknownName) {
			return name;
		}
	}

	static boolean isList(Element element) {
		return element.text() == TextKind.NONE && element.children().size() == 1
				&& element.children().get(0).max() > 1;
	}

	static boolean isTextOnly(Element element) {
		return element.text() != TextKind.NONE && element.attributes().isEmpty() && element.children().isEmpty();
	}

	static String propertyName(Element childElement, Child child) {
		if (isList(childElement) || isTextOnly(childElement)) {
			return child.element();
		}
		if (child.max() > 1) {
			return child.element() + "s";
		}
		return BODY_ELEMENT.equals(child.element()) ? SCHEMA : child.element();
	}

}
