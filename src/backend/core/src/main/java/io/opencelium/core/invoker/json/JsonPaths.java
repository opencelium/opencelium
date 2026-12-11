package io.opencelium.core.invoker.json;

import io.opencelium.common.invoker.InvokerFormat;

/**
 * The JSONPath of a part of the JSON form of an invoker, from the element path of the part in the XPath form that the
 * check result gives. An error of a change names the part of the JSON form that the HTTP client sent, so the error
 * response gives this path and no line number.
 */
final class JsonPaths {

	private JsonPaths() {
	}

	/**
	 * @param format      the description of the format of the invoker
	 * @param elementPath the element path of a part, for example {@code /invoker/operations/operation[2]/@id}
	 * @return the JSONPath of the part in the JSON form, with array indexes from 0, for example
	 *         {@code $.operations[1].id}
	 */
	static String of(InvokerFormat format, String elementPath) {
		throw new UnsupportedOperationException("The JSONPath of an element path is not implemented yet.");
	}

}
