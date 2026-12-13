package io.opencelium.core.auth.totp;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.opencelium.core.auth.AuthError;

/**
 * The body of the confirmation of a TOTP setup.
 *
 * @param code the TOTP code of the authenticator app
 */
@Schema(description = "The confirmation of a TOTP setup.")
record TotpConfirmRequest(
		@Schema(description = "The TOTP code of the authenticator app: 6 digits.")
		@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

	/** Without the code: Spring writes the body of a request to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpConfirmRequest[code=****]";
	}

}
