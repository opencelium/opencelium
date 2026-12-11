package io.opencelium.core.invoker.json;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;
import io.opencelium.common.invoker.InvokerFormat.TextKind;

/**
 * How the description of the invoker format becomes the JSON form: which elements are arrays and texts, and the field
 * of each child element. The reader of a JSON form and the JSONPath of an element path both use these rules, so a field
 * and its path never differ.
 * <p>
 * A field that the format does not have is an unknown element, and its key can be any text: a text with a {@code /}, a
 * {@code @} or a position such as {@code [3]}, which an element path cannot carry, and also the name of an element
 * that the format has at that place, for example {@code field} next to the array {@code fields}, which the check would
 * take for that element. So the name of an unknown element is the marker {@value #UNKNOWN_MARKER}, which no name of the
 * format has, followed by the key in the URL form, which has none of the characters of an element path. The JSONPath of
 * an element reads the key back from each name with the marker, and takes any other name as it is.
 */
final class JsonFields {

	/** The element of a request and of a response that is the field {@value #SCHEMA}. */
	static final String BODY_ELEMENT = "body";

	static final String SCHEMA = "schema";

	/** The field of a request and of a response that holds the sample body, which the model does not have. */
	static final String SAMPLE_BODY = "body";

	/** The start of the name of an unknown element. No name of the invoker format starts with it. */
	static final String UNKNOWN_MARKER = "~";

	private JsonFields() {
	}

	/**
	 * @param key the key of a field of a JSON object that the format does not have
	 * @return the name of the unknown element of the field: the marker and the key with each character other than a
	 *         letter, a digit, {@code -}, {@code _}, {@code .} and {@code *} as {@code %} and its bytes in hexadecimal,
	 *         and a space as {@code +}
	 */
	static String unknownName(String key) {
		return UNKNOWN_MARKER + URLEncoder.encode(key, StandardCharsets.UTF_8);
	}

	/**
	 * @param name the name of an element in an element path
	 * @return the key of the field when the name is the name of an unknown element, as {@link #unknownName} gives it;
	 *         else the name itself
	 */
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

	/** @return {@code true} for an element that only holds a list of 1 kind of child, which is an array */
	static boolean isList(Element element) {
		return element.text() == TextKind.NONE && element.children().size() == 1
				&& element.children().get(0).max() > 1;
	}

	/** @return {@code true} for an element with a text and without an attribute and a child, which is a text */
	static boolean isTextOnly(Element element) {
		return element.text() != TextKind.NONE && element.attributes().isEmpty() && element.children().isEmpty();
	}

	/**
	 * @param childElement the description of the child element in its parent
	 * @param child        the child as the parent permits it
	 * @return the field of the JSON object of the parent that holds the child: the name of the element for a list and
	 *         for a text, the plural name for a child that repeats without a list element, and {@value #SCHEMA} for the
	 *         element {@value #BODY_ELEMENT}
	 */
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
