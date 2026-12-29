package io.opencelium.core.invoker.store;

import java.util.Collection;
import java.util.List;

/** Names no resource: the resource can belong to another OpenCelium user. */
public final class InvokerInUseException extends RuntimeException {

	private final List<String> keys;

	InvokerInUseException(Collection<String> keys) {
		super("An invoker of the request is in use.");
		if (keys.isEmpty()) {
			throw new IllegalArgumentException("A refusal for an invoker in use names at least 1 invoker key.");
		}
		this.keys = List.copyOf(keys);
	}

	public List<String> keys() {
		return keys;
	}

}
