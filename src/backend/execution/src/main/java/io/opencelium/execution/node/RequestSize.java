package io.opencelium.execution.node;

import io.opencelium.execution.request.RequestLimits;

/**
 * A small node could otherwise fill the memory, because a request repeats a value for each {@code :name} part of the
 * URL and a name for each element of a list. The caller must count a part before it keeps the part.
 */
final class RequestSize {

	private final NodeErrors errors;

	private long characters;

	RequestSize(NodeErrors errors) {
		this.errors = errors;
	}

	boolean add(NodeField field, long more) {
		characters += more;
		if (characters > RequestLimits.MAX_CHARACTERS) {
			errors.tooManyCharacters(field);
			return false;
		}
		return true;
	}

}
