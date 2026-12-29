package io.opencelium.core.auth.oidc;

/**
 * The log shows the message, so {@code reason} must hold no part of the ID token. There is no cause, because the
 * message of the decoder can quote the claims.
 */
final class InvalidIdTokenException extends RuntimeException {

	InvalidIdTokenException(String providerId, String reason) {
		super("The ID token for the OIDC provider " + providerId + " is not valid: " + reason + ".");
	}

}
