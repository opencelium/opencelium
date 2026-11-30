package io.opencelium.core.secrets;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * 1 secret of a tenant, encrypted with the DEK of that tenant: a tenant document of the tenant's own database. Core
 * reads, writes and deletes it only through the tenant-document access, so a secret of another tenant does not exist
 * for the current tenant. It has the fields of {@link SecretDocument}, which is the form that {@link SecretCipher}
 * gives and takes.
 *
 * @param id         the secret ID, which the secret reference names
 * @param tenantId   the tenant that owns the secret
 * @param dekVersion the version of the DEK of the tenant that encrypted the secret
 * @param iv         the 12-byte GCM nonce, new for each encryption
 * @param ciphertext the encrypted value followed by the 16-byte GCM tag
 */
@Document(TenantSecretDocument.COLLECTION)
record TenantSecretDocument(@Id String id, String tenantId, int dekVersion, byte[] iv, byte[] ciphertext,
		Instant createdAt) implements TenantDocument {

	/** The collection of the secrets of the tenants. */
	static final String COLLECTION = "tenant_secrets";

	/** The field of the secret ID in each document. */
	static final String ID = "_id";

	/** The stored form of a secret that the cipher encrypted for a tenant. */
	static TenantSecretDocument of(SecretDocument encrypted) {
		return new TenantSecretDocument(encrypted.id(), encrypted.tenantId(), encrypted.dekVersion(), encrypted.iv(),
				encrypted.ciphertext(), encrypted.createdAt());
	}

	/** The form that the cipher decrypts. */
	SecretDocument toSecretDocument() {
		return new SecretDocument(id, tenantId, dekVersion, iv, ciphertext, createdAt);
	}

	/** The ID, the owner and the DEK version; never the ciphertext. */
	@Override
	public String toString() {
		return "TenantSecretDocument[id=" + id + ", tenant=" + tenantId + ", dekVersion=" + dekVersion + "]";
	}

}
