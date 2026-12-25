package io.opencelium.core.secrets.keys;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A key pair of the job messages with its private key encrypted with the system data key by
 * {@link JobMessageKeyCipher}. Data of the installation itself, not of a tenant: it is in the database that the yml
 * file names, in a collection of its own, so that no other loader reads it as a key of another kind.
 *
 * @param version    the version of the key pair, from 1; a unique index accepts 1 document for each purpose and version
 * @param publicKey  the public key in its X.509 form, readable
 * @param iv         12-byte GCM nonce, new for each encryption
 * @param ciphertext the encrypted 32-byte private key followed by the 16-byte GCM tag
 */
@Document(EncryptedJobMessageKey.COLLECTION)
record EncryptedJobMessageKey(@Id String id, JobMessageKeyPurpose purpose, int version, byte[] publicKey, byte[] iv,
		byte[] ciphertext, Instant createdAt) {

	/** The collection of the key pairs, in the database that the yml file names. */
	static final String COLLECTION = "job_message_keys";

	static final String PURPOSE = "purpose";

	static final String VERSION = "version";

	@Override
	public String toString() {
		return "EncryptedJobMessageKey[id=" + id + ", purpose=" + purpose + ", version=" + version + "]";
	}

}
