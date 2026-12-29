package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import org.apache.commons.logging.Log;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

final class SecretWrites {

	private SecretWrites() {
	}

	static SecretReference store(SecretProvider secrets, TenantId tenant, String value) {
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		try {
			return secrets.store(tenant, bytes);
		}
		finally {
			Arrays.fill(bytes, (byte) 0);
		}
	}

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
	 * Only for secrets that no connector names any more: one that stays is a ciphertext that nothing reads. The text of
	 * a failure can hold a secret ID, so the caller gets the number only.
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

	static void deleteSessionSecrets(SecretProvider secrets, Log log, String connectorKey, TenantId tenant,
			Collection<String> secretIds) {
		int failed = deleteCountingFailures(secrets, tenant, secretIds);
		if (failed > 0) {
			log.warn("The connector " + connectorKey + " no longer keeps some values of its connector session, and core"
					+ " could not delete " + failed + " of their secrets from the secret storage.");
		}
	}

}
