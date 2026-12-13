package io.opencelium.core.auth.totp;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.secrets.NewTotpSecret;

/**
 * The response to the start of a TOTP setup.
 *
 * @param totpSecret the Base32 text of the TOTP secret
 * @param otpauthUri the otpauth URI of the TOTP secret
 */
@Schema(description = "The new TOTP secret of a setup, which core shows 1 time.")
record TotpSetupResponse(@Schema(description = "The TOTP secret as a Base32 text, for a manual entry in the"
		+ " authenticator app.") String totpSecret,
		@Schema(description = "The otpauth URI of the TOTP secret, for a QR code.") String otpauthUri) {

	static TotpSetupResponse of(NewTotpSecret secret) {
		return new TotpSetupResponse(secret.text(), secret.otpauthUri().toString());
	}

	/** Without the TOTP secret: Spring writes the body of a response to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpSetupResponse[totpSecret=****, otpauthUri=****]";
	}

}
