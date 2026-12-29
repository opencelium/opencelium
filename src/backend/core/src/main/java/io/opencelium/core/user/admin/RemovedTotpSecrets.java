package io.opencelium.core.user.admin;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Component;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.user.store.UserTotpResult;

@Component
final class RemovedTotpSecrets {

	private static final Log log = LogFactory.getLog(RemovedTotpSecrets.class);

	private final SecretProvider secrets;

	RemovedTotpSecrets(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/**
	 * Only after the references left the user document: a delete that fails then leaves a secret without a reference,
	 * and never a reference without a secret.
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
