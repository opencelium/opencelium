package io.opencelium.core.auth.totp;

import io.opencelium.core.auth.AuthError;

/**
 * A request of a TOTP endpoint that core refuses with an error response of {@link AuthError}. The exception holds the
 * error and a reason for the log; the endpoint answers it with the response of the error.
 */
final class TotpRefusedException extends RuntimeException {

	private final AuthError error;

	/**
	 * @param error  the error response of the refusal
	 * @param reason the reason for the log, with the ID of the OpenCelium user when there is one; never a TOTP secret, a
	 *               TOTP code, a recovery code or a token
	 */
	TotpRefusedException(AuthError error, String reason) {
		super(reason);
		this.error = error;
	}

	AuthError error() {
		return error;
	}

}
