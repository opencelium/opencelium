package io.opencelium.core.authz;

import java.util.Collection;
import java.util.List;

import org.springframework.security.access.AccessDeniedException;

/**
 * The refusal of a request whose OpenCelium user has an access level on a resource that is too low for the operation.
 * It is an access-denied exception of Spring Security, so the access-denied handler of the main chain answers it with
 * the status code 403, as each other refused permission. The refusal of a request on 1 resource names no key. The
 * refusal of a request on a list of resources names the key of each refused resource, so that the HTTP client knows
 * which resources of the list it cannot use.
 */
public final class ResourceAccessDeniedException extends AccessDeniedException {

	private static final String MESSAGE = "The access level of the OpenCelium user is too low for this request.";

	private final List<String> keys;

	/** The refusal of a request on 1 resource: it names no key. */
	public ResourceAccessDeniedException() {
		super(MESSAGE);
		this.keys = List.of();
	}

	/**
	 * The refusal of a request on a list of resources.
	 *
	 * @param keys the keys of the refused resources, each 1 time, in the order of the request
	 * @throws IllegalArgumentException when the list is empty, because a refusal without a refused resource is the
	 *                                  refusal of a request on 1 resource
	 */
	public ResourceAccessDeniedException(Collection<String> keys) {
		super(MESSAGE);
		if (keys.isEmpty()) {
			throw new IllegalArgumentException("A refusal of a list names at least 1 key.");
		}
		this.keys = List.copyOf(keys);
	}

	/** @return the keys of the refused resources, each 1 time; empty for the refusal of a request on 1 resource */
	public List<String> keys() {
		return keys;
	}

}
