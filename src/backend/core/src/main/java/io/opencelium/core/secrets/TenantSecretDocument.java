package io.opencelium.core.secrets;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

@Document(TenantSecretDocument.COLLECTION)
record TenantSecretDocument(@Id String id, String tenantId, int dekVersion, byte[] iv, byte[] ciphertext,
		Instant createdAt) implements TenantDocument {

	static final String COLLECTION = "tenant_secrets";

	static final String ID = "_id";

	static TenantSecretDocument of(SecretDocument encrypted) {
		return new TenantSecretDocument(encrypted.id(), encrypted.tenantId(), encrypted.dekVersion(), encrypted.iv(),
				encrypted.ciphertext(), encrypted.createdAt());
	}

	SecretDocument toSecretDocument() {
		return new SecretDocument(id, tenantId, dekVersion, iv, ciphertext, createdAt);
	}

	@Override
	public String toString() {
		return "TenantSecretDocument[id=" + id + ", tenant=" + tenantId + ", dekVersion=" + dekVersion + "]";
	}

}
