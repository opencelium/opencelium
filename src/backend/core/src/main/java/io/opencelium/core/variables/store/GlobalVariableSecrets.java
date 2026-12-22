package io.opencelium.core.variables.store;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Component;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

/**
 * The writes of the values of the secret global variables to the secret storage. Each value is 1 secret of the tenant.
 * This class has no operation that reads a secret, because no operation of a global variable needs the plaintext.
 */
@Component
class GlobalVariableSecrets {

	private static final Log log = LogFactory.getLog(GlobalVariableSecrets.class);

	private final SecretProvider secrets;

	GlobalVariableSecrets(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/**
	 * Keeps the value as 1 new secret of the tenant. The bytes of the value are zeroed after the write, whether the write
	 * succeeds or fails.
	 *
	 * @param tenant the owner of the secret, which is the tenant of the global variable
	 * @param value  the value of the secret global variable
	 * @return the ID of the new secret
	 */
	String keep(TenantId tenant, String value) {
		byte[] plaintext = value.getBytes(StandardCharsets.UTF_8);
		try {
			return secrets.store(tenant, plaintext).id();
		}
		finally {
			Arrays.fill(plaintext, (byte) 0);
		}
	}

	/**
	 * Deletes a secret that no global variable names. A delete that fails does not change the result of the caller: it
	 * leaves only a ciphertext that nothing reads, and 1 warning. The warning has the global variable key and the class of
	 * the exception, and neither the secret ID nor the text of the exception, which can hold it.
	 *
	 * @param tenant   the owner of the secret, which is the tenant of the global variable
	 * @param key      the key of the global variable that the secret was written for
	 * @param secretId the ID of the secret; {@code null} when there is no secret to delete
	 */
	void delete(TenantId tenant, String key, String secretId) {
		if (secretId == null) {
			return;
		}
		try {
			secrets.delete(new SecretReference(tenant, secretId));
		}
		catch (RuntimeException failure) {
			log.warn("The secret storage still has a secret that the global variable " + key
					+ " does not use, because its delete failed with an exception of the class "
					+ failure.getClass().getName() + ".");
		}
	}

}
