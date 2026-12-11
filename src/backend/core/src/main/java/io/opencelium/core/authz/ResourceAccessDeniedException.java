package io.opencelium.core.authz;

import java.util.List;

import org.springframework.security.access.AccessDeniedException;

/**
 * The refusal of a request whose OpenCelium user has an access level on a resource that is too low for the operation.
 * It is an access-denied exception of Spring Security, so the access-denied handler of the main chain answers it with
 * the status code 403, as each other refused permission. The refusal of a request on 1 resource names no key.
 */
public final class ResourceAccessDeniedException extends AccessDeniedException {

	private static final String MESSAGE = "The access level of the OpenCelium user is too low for this request.";

	private final List<String> keys;

	/** The refusal of a request on 1 resource: it names no key. */
	public ResourceAccessDeniedException() {
		super(MESSAGE);
		throw new UnsupportedOperationException();
	}

	/** @return the keys of the refused resources, each 1 time; empty for the refusal of a request on 1 resource */
	public List<String> keys() {
		throw new UnsupportedOperationException();
	}

}
