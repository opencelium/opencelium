package io.opencelium.core.auth.totp;

import io.opencelium.core.secrets.NewTotpSecret;

/**
 * The response to the start of a TOTP setup.
 *
 * @param totpSecret the Base32 text of the TOTP secret
 * @param otpauthUri the otpauth URI of the TOTP secret
 */
record TotpSetupResponse(String totpSecret, String otpauthUri) {

	static TotpSetupResponse of(NewTotpSecret secret) {
		return new TotpSetupResponse(secret.text(), secret.otpauthUri().toString());
	}

	/** Without the TOTP secret: Spring writes the body of a response to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpSetupResponse[totpSecret=****, otpauthUri=****]";
	}

}
