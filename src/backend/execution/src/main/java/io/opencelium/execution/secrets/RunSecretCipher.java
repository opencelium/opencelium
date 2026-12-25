package io.opencelium.execution.secrets;

import java.security.GeneralSecurityException;

import javax.crypto.SecretKey;

import io.opencelium.common.transport.CiphertextPlace;

/**
 * Encrypts and decrypts 1 secret of a run with the key of the run: core encrypts it for the job message, and the engine
 * decrypts it for a request. The associated data of the ciphertext has the run ID and the place of the secret, so a
 * ciphertext of another run or at another place does not decrypt.
 */
public final class RunSecretCipher {

	private RunSecretCipher() {
	}

	/**
	 * Each call gives another ciphertext, also for the same secret.
	 *
	 * @param run       the run ID
	 * @param plaintext the secret; the caller zeroes it
	 * @return the ciphertext as a Base64 text
	 */
	public static String encrypt(SecretKey key, String run, CiphertextPlace place, byte[] plaintext) {
		throw new UnsupportedOperationException();
	}

	/**
	 * @param run        the run ID
	 * @param ciphertext the text of {@link #encrypt}, which can be changed or damaged
	 * @return the secret, a new array that the caller zeroes after use
	 * @throws GeneralSecurityException when the text is no ciphertext, and when the key, the run or the place is not the one
	 *                                  of the encryption
	 */
	public static byte[] decrypt(SecretKey key, String run, CiphertextPlace place, String ciphertext)
			throws GeneralSecurityException {
		throw new UnsupportedOperationException();
	}

}
