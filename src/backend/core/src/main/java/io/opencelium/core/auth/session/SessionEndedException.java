package io.opencelium.core.auth.session;

final class SessionEndedException extends RuntimeException {

	/** The log shows {@code reason}, so it must hold no token and no login code. */
	SessionEndedException(String reason) {
		super(reason);
	}

}
