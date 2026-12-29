package io.opencelium.core.authz;

import java.util.Collection;
import java.util.List;

import org.springframework.security.access.AccessDeniedException;

public final class ResourceAccessDeniedException extends AccessDeniedException {

	private static final String MESSAGE = "The access level of the OpenCelium user is too low for this request.";

	private final List<String> keys;

	public ResourceAccessDeniedException() {
		super(MESSAGE);
		this.keys = List.of();
	}

	/**
	 * Only the keys of resources on which the OpenCelium user has an access level: the response shows them, and another
	 * key would show that its resource exists.
	 */
	public ResourceAccessDeniedException(Collection<String> keys) {
		super(MESSAGE);
		if (keys.isEmpty()) {
			throw new IllegalArgumentException("A refusal of a list names at least 1 key.");
		}
		this.keys = List.copyOf(keys);
	}

	public List<String> keys() {
		return keys;
	}

}
