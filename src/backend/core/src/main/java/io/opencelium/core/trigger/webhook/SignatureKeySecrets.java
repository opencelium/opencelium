package io.opencelium.core.trigger.webhook;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

@Component
class SignatureKeySecrets {

	private static final Log log = LogFactory.getLog(SignatureKeySecrets.class);

	private final SecretProvider secrets;

	SignatureKeySecrets(SecretProvider secrets) {
		this.secrets = secrets;
	}

	String keep(TenantId tenant, SignatureKey signatureKey) {
		byte[] plaintext = signatureKey.text().getBytes(StandardCharsets.UTF_8);
		try {
			return secrets.store(tenant, plaintext).id();
		}
		finally {
			Arrays.fill(plaintext, (byte) 0);
		}
	}

	/// Only for a secret that no stored webhook names. `secretId` is null for a webhook without a signature key.
	void delete(TenantId tenant, String webhookKey, @Nullable String secretId) {
		if (secretId == null) {
			return;
		}
		try {
			secrets.delete(new SecretReference(tenant, secretId));
		}
		catch (RuntimeException failure) {
			// No error for the caller: only a ciphertext stays that nothing reads. The text of the exception can hold the
			// secret ID.
			log.warn("The secret storage still has a signature key that the webhook " + webhookKey
					+ " does not use, because its delete failed with an exception of the class "
					+ failure.getClass().getName() + ".");
		}
	}

}
