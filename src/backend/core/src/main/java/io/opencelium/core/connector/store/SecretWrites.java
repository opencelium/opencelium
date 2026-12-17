package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import org.apache.commons.logging.Log;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

/**
 * The writes of the connector storage to the secret storage that more than 1 class of the storage makes: the write of a
 * value as 1 secret of a tenant, and the delete of secrets. The functions take the secret provider of their caller, so
 * that each class keeps the collaborators that it was given.
 */
final class SecretWrites {

	private SecretWrites() {
	}

	/**
	 * Keeps the value as 1 secret of the tenant. The bytes of the value are zeroed after the write, whether the write
	 * succeeds or fails.
	 */
	static SecretReference store(SecretProvider secrets, TenantId tenant, String value) {
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		try {
			return secrets.store(tenant, bytes);
		}
		finally {
			Arrays.fill(bytes, (byte) 0);
		}
	}

	/**
	 * Deletes each secret, also after a delete that fails, so that 1 failure leaves no other new secret behind.
	 *
	 * @throws RuntimeException the first failure, with the later failures as suppressed exceptions
	 */
	static void deleteAll(SecretProvider secrets, List<SecretReference> references) {
		RuntimeException failure = null;
		for (SecretReference reference : references) {
			try {
				secrets.delete(reference);
			}
			catch (RuntimeException deleteFailed) {
				if (failure == null) {
					failure = deleteFailed;
				}
				else {
					failure.addSuppressed(deleteFailed);
				}
			}
		}
		if (failure != null) {
			throw failure;
		}
	}

	/**
	 * Deletes each secret, each also after a delete that fails.
	 *
	 * @return the number of secrets whose delete failed; the failure itself is not kept, because its text can hold a
	 *         secret ID
	 */
	static int deleteCountingFailures(SecretProvider secrets, TenantId tenant, Collection<String> secretIds) {
		int failed = 0;
		for (String secretId : secretIds) {
			try {
				secrets.delete(new SecretReference(tenant, secretId));
			}
			catch (RuntimeException deleteFailed) {
				failed++;
			}
		}
		return failed;
	}

	/**
	 * Deletes each secret that a connector session no longer names, each also after a delete that fails: no connector
	 * names these secrets any more, so a failure leaves only a ciphertext that nothing reads. The warning has the
	 * connector key and the number of failures, and neither a secret ID nor the text of a failure, which can hold one.
	 */
	static void deleteSessionSecrets(SecretProvider secrets, Log log, String connectorKey, TenantId tenant,
			Collection<String> secretIds) {
		int failed = deleteCountingFailures(secrets, tenant, secretIds);
		if (failed > 0) {
			log.warn("The connector " + connectorKey + " no longer keeps some values of its connector session, and core"
					+ " could not delete " + failed + " of their secrets from the secret storage.");
		}
	}

}
