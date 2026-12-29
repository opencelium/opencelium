package io.opencelium.core.authz;

import org.springframework.security.core.AuthenticationException;

/** An authentication error, so that a deleted sender gets the answer to an invalid token and not a 403. */
final class UnknownSenderException extends AuthenticationException {

	UnknownSenderException() {
		super("The current tenant has no OpenCelium user with the user ID of the session JWT.");
	}

}
