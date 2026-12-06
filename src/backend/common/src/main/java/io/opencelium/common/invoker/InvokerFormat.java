package io.opencelium.common.invoker;

import java.util.Map;

/**
 * The description of the invoker format: each element with its attributes, their types and fixed lists, its child
 * elements with their counts, and its text. It is the 1 source of the structure of an invoker file: the check of a
 * file examines the structure with it, and the XSD file and the JSON schema of the format are derived from it.
 */
public final class InvokerFormat {

	private InvokerFormat() {
	}

	/** @return the description of the version 1 of the format, the value 1 of the attribute {@code formatVersion} */
	public static InvokerFormat version1() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * A list element becomes an array and an element with only a text becomes a text in the JSON form, so only the
	 * other elements have a record.
	 *
	 * @return the record of the invoker model of each element that becomes a JSON object, by the name of the element
	 */
	Map<String, Class<? extends Record>> models() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
