package io.opencelium.core.workflow.edit;

import java.util.List;
import java.util.Optional;

/**
 * A JSON Pointer (RFC 6901): the steps from a JSON value to 1 part of it. A step is the key of a value in an object, or
 * the index of an element in a list as text.
 *
 * @param steps the steps without an escape sequence; none for the full value
 */
record JsonPointer(List<String> steps) {

	/**
	 * Reads the text form of a pointer.
	 *
	 * @param text the text form, for example {@code /draft/nodes/createCI_1/url}
	 * @return the pointer; nothing when the text breaks the syntax of RFC 6901
	 */
	static Optional<JsonPointer> parse(String text) {
		throw new UnsupportedOperationException();
	}

}
