package io.opencelium.core.auth.totp;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.opencelium.core.auth.AuthError;

/**
 * The body of the end of a login with TOTP on.
 *
 * @param totpChallenge the TOTP challenge that the response of the login gave
 * @param code          the TOTP code of the authenticator app or a recovery code
 */
@Schema(description = "The TOTP challenge and a code of the end of a login with TOTP.")
record TotpLoginRequest(
		@Schema(description = "The TOTP challenge that the response of the login gave.")
		@NotNull @Size(max = AuthError.MAX_LENGTH) String totpChallenge,
		@Schema(description = "A TOTP code of the authenticator app or a recovery code.")
		@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

	/** Without the TOTP challenge and the code: Spring writes the body of a request to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpLoginRequest[totpChallenge=****, code=****]";
	}

}
