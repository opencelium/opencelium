package io.opencelium.core.user.admin;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Component;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.user.store.UserTotpResult;

/**
 * Deletes the secrets that removed TOTP data referred to: the TOTP secret and each unused recovery code. The store
 * removed the references from the user document before, so a delete that fails leaves a ciphertext without a reference
 * and never a reference without a secret.
 */
@Component
final class RemovedTotpSecrets {

	private static final Log log = LogFactory.getLog(RemovedTotpSecrets.class);

	private final SecretProvider secrets;

	RemovedTotpSecrets(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/**
	 * Deletes each secret of the removed TOTP data. A secret that does not delete stops no other delete and fails no
	 * request: the method writes a warning with the secret reference and the user ID, and no plaintext.
	 */
	void deleteAll(UserTotpResult.Removed removed) {
		for (SecretReference secret : removed.secrets()) {
			try {
				secrets.delete(secret);
			}
			catch (RuntimeException failure) {
				log.warn("The secret " + secret.id() + " of the TOTP data of the OpenCelium user " + removed.userId()
						+ " did not delete; its ciphertext stays without a reference.", failure);
			}
		}
	}

}
