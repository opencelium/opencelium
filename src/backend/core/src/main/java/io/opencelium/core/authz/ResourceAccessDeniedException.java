package io.opencelium.core.authz;

import java.util.Collection;
import java.util.List;

import org.springframework.security.access.AccessDeniedException;

/**
 * The refusal of a request on 1 resource names no key. The refusal of a request on a list of resources names the key of
 * each refused resource, so that the HTTP client knows which resources of the list it cannot use.
 */
public final class ResourceAccessDeniedException extends AccessDeniedException {

	private static final String MESSAGE = "The access level of the OpenCelium user is too low for this request.";

	private final List<String> keys;

	public ResourceAccessDeniedException() {
		super(MESSAGE);
		this.keys = List.of();
	}

	/**
	 * @param keys only the keys of resources on which the OpenCelium user has an access level, because the response
	 *             shows them: another key would show that its resource exists. Each 1 time, in the order of the
	 *             request.
	 * @throws IllegalArgumentException when the list is empty
	 */
	public ResourceAccessDeniedException(Collection<String> keys) {
		super(MESSAGE);
		if (keys.isEmpty()) {
			throw new IllegalArgumentException("A refusal of a list names at least 1 key.");
		}
		this.keys = List.copyOf(keys);
	}

	/** @return empty for the refusal of a request on 1 resource */
	public List<String> keys() {
		return keys;
	}

}
