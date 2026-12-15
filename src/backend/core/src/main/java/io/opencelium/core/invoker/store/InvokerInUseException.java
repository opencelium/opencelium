package io.opencelium.core.invoker.store;

import java.util.Collection;
import java.util.List;

/**
 * The refusal of the delete of 1 invoker or of a list of invokers, because a resource of the current tenant, for
 * example a connector, uses at least 1 invoker of the request. Core deleted no invoker of the request, also not an
 * invoker of the list that no resource uses. The exception names only the invoker keys in use, which the HTTP client
 * sent, and no resource, because a resource can belong to another OpenCelium user.
 */
public final class InvokerInUseException extends RuntimeException {

	private final List<String> keys;

	/**
	 * @param keys the invoker keys of the request that a resource uses, each 1 time, in the order of the request
	 * @throws IllegalArgumentException when the list is empty, because a refusal without an invoker in use is no refusal
	 */
	InvokerInUseException(Collection<String> keys) {
		super("An invoker of the request is in use.");
		if (keys.isEmpty()) {
			throw new IllegalArgumentException("A refusal for an invoker in use names at least 1 invoker key.");
		}
		this.keys = List.copyOf(keys);
	}

	/** @return the invoker keys in use, each 1 time, in the order of the request */
	public List<String> keys() {
		return keys;
	}

}
