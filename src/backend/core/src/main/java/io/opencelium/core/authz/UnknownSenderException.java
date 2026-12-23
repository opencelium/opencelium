package io.opencelium.core.authz;

import org.springframework.security.core.AuthenticationException;

/**
 * The session JWT of a request is valid, but the current tenant has no OpenCelium user with its user ID any more, for
 * example because the user was deleted after its login. Each rule of the access control that reads the stored sender
 * throws it: the rule "installation admin", the rule "tenant admin" with the stored sender, the rule "member", the rule
 * of a request that keeps data for its sender, and the rule of a change that needs a confirmed sender. It is an
 * authentication error of Spring Security, so the security filter chain answers the request as a request without a valid
 * token: the status code 401, the header {@code WWW-Authenticate} and no body. The message holds no value of the user.
 */
final class UnknownSenderException extends AuthenticationException {

	UnknownSenderException() {
		super("The current tenant has no OpenCelium user with the user ID of the session JWT.");
	}

}
