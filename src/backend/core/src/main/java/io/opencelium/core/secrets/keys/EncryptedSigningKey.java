package io.opencelium.core.secrets.keys;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(EncryptedSigningKey.COLLECTION)
public record EncryptedSigningKey(@Id String id, int version, byte[] iv, byte[] ciphertext, Instant createdAt) {

	/** Not in {@code keys}: the startup checks take any document of {@code keys} for a wrapped data key. */
	public static final String COLLECTION = "signing_keys";

	static final String VERSION = "version";

	@Override
	public String toString() {
		return "EncryptedSigningKey[id=" + id + ", version=" + version + "]";
	}

}
