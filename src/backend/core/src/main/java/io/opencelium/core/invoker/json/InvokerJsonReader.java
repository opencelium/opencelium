package io.opencelium.core.invoker.json;

import java.util.Map;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.XmlElement;

/**
 * Reads the JSON form of an invoker into the element tree of the invoker format, so that the check of an invoker file
 * can examine a JSON form. The description of the format gives the element and the attribute of each field. The sample
 * body of a request and of a response is no part of the model, so the reader does not read it. An element of a JSON
 * form has no line number, and the order of the elements is the order of the fields of the JSON form.
 */
final class InvokerJsonReader {

	private InvokerJsonReader() {
	}

	/**
	 * @param format   the description of the format of the invoker
	 * @param jsonForm the fields of the JSON object of the invoker, as a JSON parser gives them: maps, lists, texts,
	 *                 numbers, booleans and {@code null}
	 * @return the root element of the element tree of the JSON form
	 */
	static XmlElement read(InvokerFormat format, Map<String, Object> jsonForm) {
		throw new UnsupportedOperationException("The read of a JSON form is not implemented yet.");
	}

}
