package io.opencelium.core.auth.shared;

/**
 * Other logins still wait for the external login server, and the login got no place. Core sent no request for it, so the
 * same login can succeed later.
 */
public final class LoginPlacesBusyException extends RuntimeException {

	LoginPlacesBusyException() {
		super("The login got no place.");
	}

}
