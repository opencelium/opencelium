package io.opencelium.core.secrets;

import java.net.URI;

import io.opencelium.common.secret.SecretReference;

/** A new TOTP secret, as the setup response shows it 1 time. */
public record NewTotpSecret(SecretReference reference, String text, URI otpauthUri) {

	/** Without the TOTP secret: the Base32 text and the otpauth URI both hold it. */
	@Override
	public String toString() {
		return "NewTotpSecret[reference=" + reference + ", text=****, otpauthUri=****]";
	}

}
