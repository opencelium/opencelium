package io.opencelium.core.auth.totp;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.opencelium.core.auth.AuthError;

/**
 * The body of the confirmation of a TOTP setup.
 *
 * @param code the TOTP code of the authenticator app
 */
record TotpConfirmRequest(@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

	/** Without the code: Spring writes the body of a request to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpConfirmRequest[code=****]";
	}

}
