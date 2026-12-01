package io.opencelium.core.secrets;

import java.time.Instant;
import java.util.OptionalLong;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;

/**
 * Compares a TOTP code with a TOTP secret of the secret provider: the TOTP code of RFC 6238 with HMAC-SHA1, 6 digits
 * and a time step of 30 seconds from the start of the epoch. A code of the time step of the instant, of the step before
 * it or of the step after it is accepted. The caller gets only the accepted time step, never the TOTP secret, and the
 * plaintext of the TOTP secret is zeroed after each comparison.
 */
public final class TotpCodes {

	private final SecretProvider secrets;

	TotpCodes(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/**
	 * @param secret the secret reference of the TOTP secret
	 * @param code   the TOTP code that the person gives
	 * @param at     the instant of the comparison
	 * @return the time step whose TOTP code is the code: the step of the instant, the step before it or the step after
	 *         it; nothing when no step of these 3 has the code, or the code is not 6 digits
	 */
	public OptionalLong acceptedTimeStep(SecretReference secret, String code, Instant at) {
		throw new UnsupportedOperationException("not implemented yet");
	}

}
