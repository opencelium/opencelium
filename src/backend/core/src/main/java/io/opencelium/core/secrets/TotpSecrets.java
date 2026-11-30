package io.opencelium.core.secrets;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;

/**
 * Makes the TOTP secret of a TOTP setup. The secret provider keeps each TOTP secret as a secret of its tenant.
 */
public final class TotpSecrets {

	private final SecretProvider secrets;

	TotpSecrets(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/**
	 * Makes a new random TOTP secret and keeps it as a secret of the owner.
	 *
	 * @param owner    the tenant of the OpenCelium user
	 * @param username the username of the OpenCelium user, for the otpauth URI
	 * @return the secret reference, the Base32 text and the otpauth URI of the new TOTP secret
	 */
	public NewTotpSecret create(TenantId owner, String username) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
