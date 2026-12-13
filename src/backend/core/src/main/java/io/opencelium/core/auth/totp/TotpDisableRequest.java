package io.opencelium.core.auth.totp;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.opencelium.core.auth.AuthError;

/**
 * The body of the end of TOTP for the current user.
 *
 * @param password the password of the current user
 * @param code     a TOTP code of the authenticator app or a recovery code
 */
@Schema(description = "The password and a code of the end of TOTP.")
record TotpDisableRequest(
		@Schema(description = "The password of the current OpenCelium user.")
		@NotNull @Size(max = AuthError.MAX_LENGTH) String password,
		@Schema(description = "A TOTP code of the authenticator app or a recovery code.")
		@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

	/** Without the password and the code: Spring writes the body of a request to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpDisableRequest[password=****, code=****]";
	}

}
