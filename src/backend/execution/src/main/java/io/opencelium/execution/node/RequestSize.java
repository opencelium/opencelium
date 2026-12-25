package io.opencelium.execution.node;

import io.opencelium.execution.request.RequestLimits;

/**
 * Counts the characters that the parameters, the headers and the fields of a form give to the request of 1 node. A small
 * node could otherwise fill the memory, because a request repeats a value for each {@code :name} part of the URL and a
 * name for each element of a list. The URL, a JSON body and a text body are not counted, because they have no part that
 * the request repeats. The values of the items in them have their own count in
 * {@link io.opencelium.execution.request.ItemValues}, and each value of the run in them has the limits of the run.
 * <p>
 * A fill does not know the full text of a part with a placeholder, but the node already keeps the values of the run in it.
 * So the fill counts only these values, and the send counts the full text.
 */
final class RequestSize {

	private final NodeErrors errors;

	private long characters;

	/** @param errors gets the error of the field that goes above {@value RequestLimits#MAX_CHARACTERS} characters */
	RequestSize(NodeErrors errors) {
		this.errors = errors;
	}

	/**
	 * Counts a part of the request. The caller keeps the part only after this call.
	 *
	 * @param field the field that gives the part
	 * @param more  the characters of the part as they go into the request; fewer when only the send knows the full text
	 * @return {@code false} when the request is above the limit; the field then has the last error of the node
	 */
	boolean add(NodeField field, long more) {
		characters += more;
		if (characters > RequestLimits.MAX_CHARACTERS) {
			errors.tooManyCharacters(field);
			return false;
		}
		return true;
	}

}
