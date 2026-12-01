package io.opencelium.core.secrets;

import java.net.URI;

import io.opencelium.common.secret.SecretReference;

/**
 * A new TOTP secret, as the setup response shows it 1 time.
 *
 * @param reference  the secret reference of the kept TOTP secret
 * @param text       the Base32 text of the TOTP secret, which a person types into an authenticator app
 * @param otpauthUri the otpauth URI of the TOTP secret, which an authenticator app reads from a QR code
 */
public record NewTotpSecret(SecretReference reference, String text, URI otpauthUri) {

	/** Without the TOTP secret: the Base32 text and the otpauth URI both hold it. */
	@Override
	public String toString() {
		return "NewTotpSecret[reference=" + reference + ", text=****, otpauthUri=****]";
	}

}
