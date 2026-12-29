package io.opencelium.core.secrets;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(SecretDocument.COLLECTION)
record SecretDocument(@Id String id, String tenantId, int dekVersion, byte[] iv, byte[] ciphertext,
		Instant createdAt) {

	static final String COLLECTION = "secrets";

	@Override
	public String toString() {
		return "SecretDocument[id=" + id + ", tenant=" + tenantId + ", dekVersion=" + dekVersion + "]";
	}

}
