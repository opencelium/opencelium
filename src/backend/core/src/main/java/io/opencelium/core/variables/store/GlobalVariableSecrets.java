package io.opencelium.core.variables.store;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Component;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

@Component
class GlobalVariableSecrets {

	private static final Log log = LogFactory.getLog(GlobalVariableSecrets.class);

	private final SecretProvider secrets;

	GlobalVariableSecrets(SecretProvider secrets) {
		this.secrets = secrets;
	}

	String keep(TenantId tenant, String value) {
		byte[] plaintext = value.getBytes(StandardCharsets.UTF_8);
		try {
			return secrets.store(tenant, plaintext).id();
		}
		finally {
			Arrays.fill(plaintext, (byte) 0);
		}
	}

	void delete(TenantId tenant, String key, String secretId) {
		if (secretId == null) {
			return;
		}
		try {
			secrets.delete(new SecretReference(tenant, secretId));
		}
		catch (RuntimeException failure) {
			// No error for the caller: only a ciphertext stays that nothing reads. The text of the exception can hold
			// the secret ID.
			log.warn("The secret storage still has a secret that the global variable " + key
					+ " does not use, because its delete failed with an exception of the class "
					+ failure.getClass().getName() + ".");
		}
	}

}
