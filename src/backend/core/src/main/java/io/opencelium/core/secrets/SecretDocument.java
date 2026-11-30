package io.opencelium.core.secrets;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * 1 secret, encrypted with the DEK of its owner. As a document of the {@code secrets} collection it is a secret of the
 * installation, in the database that the yml file names. It is also the form that {@link SecretCipher} gives and takes
 * for each secret, so a secret of a tenant has the same fields in {@link TenantSecretDocument}.
 *
 * @param id         the secret ID, which the secret reference names
 * @param tenantId   the owner of the secret: the reserved tenant {@code system} for a secret of the installation, the
 *                   tenant for a secret of a tenant
 * @param dekVersion the version of the DEK that encrypted the secret
 * @param iv         the 12-byte GCM nonce, new for each encryption
 * @param ciphertext the encrypted value followed by the 16-byte GCM tag
 */
@Document(SecretDocument.COLLECTION)
record SecretDocument(@Id String id, String tenantId, int dekVersion, byte[] iv, byte[] ciphertext,
		Instant createdAt) {

	/** The collection of the secrets. */
	static final String COLLECTION = "secrets";

	/** The ID, the owner and the DEK version; never the ciphertext. */
	@Override
	public String toString() {
		return "SecretDocument[id=" + id + ", tenant=" + tenantId + ", dekVersion=" + dekVersion + "]";
	}

}
