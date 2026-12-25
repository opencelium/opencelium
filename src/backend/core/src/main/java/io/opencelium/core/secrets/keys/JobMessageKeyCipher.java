package io.opencelium.core.secrets.keys;

import java.time.Instant;

/**
 * Encrypts and decrypts the private key of a key pair of the job messages with the system data key. The other fields of
 * the document are authenticated with it, so a document with a changed purpose, version or public key does not decrypt.
 */
final class JobMessageKeyCipher {

	/** @param systemDek the 32-byte system data key; the caller zeroes it after use */
	EncryptedJobMessageKey encrypt(byte[] systemDek, JobMessageKeyPair keyPair, Instant createdAt) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * @return the key pair; the caller closes it
	 * @throws WrongKeyException        when {@code systemDek} did not encrypt this private key, or the document was
	 *                                  changed
	 * @throws IllegalArgumentException when the document lacks fields or has fields of the wrong length
	 */
	JobMessageKeyPair decrypt(byte[] systemDek, EncryptedJobMessageKey stored) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
