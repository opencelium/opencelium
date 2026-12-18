package io.opencelium.core.authz;

import org.springframework.security.core.AuthenticationException;

/**
 * The session JWT of a request is valid, but the current tenant has no OpenCelium user with its user ID any more, for
 * example because the user was deleted after its login. It is an authentication error of Spring Security, so the
 * security filter chain answers the request as a request without a valid token: the status code 401, the header
 * {@code WWW-Authenticate} and no body. The message holds no value of the user.
 */
public final class UnknownSenderException extends AuthenticationException {

	public UnknownSenderException() {
		super("The current tenant has no OpenCelium user with the user ID of the session JWT.");
	}

}
