package io.opencelium.core.secrets.keys;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(EncryptedJobMessageKey.COLLECTION)
record EncryptedJobMessageKey(@Id String id, JobMessageKeyPurpose purpose, int version, byte[] publicKey, byte[] iv,
		byte[] ciphertext, Instant createdAt) {

	/** Not in {@code keys}: the startup checks take any document of {@code keys} for a wrapped data key. */
	static final String COLLECTION = "job_message_keys";

	static final String PURPOSE = "purpose";

	static final String VERSION = "version";

	@Override
	public String toString() {
		return "EncryptedJobMessageKey[id=" + id + ", purpose=" + purpose + ", version=" + version + "]";
	}

}
