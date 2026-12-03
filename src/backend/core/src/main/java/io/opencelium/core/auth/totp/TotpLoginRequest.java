package io.opencelium.core.auth.totp;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.opencelium.core.auth.AuthError;

/**
 * The body of the end of a login with TOTP on.
 *
 * @param totpChallenge the TOTP challenge that the response of the login gave
 * @param code          the TOTP code of the authenticator app or a recovery code
 */
record TotpLoginRequest(@NotNull @Size(max = AuthError.MAX_LENGTH) String totpChallenge,
		@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

	/** Without the TOTP challenge and the code: Spring writes the body of a request to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpLoginRequest[totpChallenge=****, code=****]";
	}

}
