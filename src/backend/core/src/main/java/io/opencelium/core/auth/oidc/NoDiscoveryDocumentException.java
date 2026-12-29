package io.opencelium.core.auth.oidc;

/**
 * The log shows the message, so {@code reason} must hold no part of an answer of the IdP. There is no cause, because
 * the message of the HTTP client or of the JSON parser can quote the answer.
 */
final class NoDiscoveryDocumentException extends RuntimeException {

	NoDiscoveryDocumentException(String providerId, String reason) {
		super("The OIDC provider " + providerId + " has no usable discovery document: " + reason + ".");
	}

}
