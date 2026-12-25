package io.opencelium.execution.secrets;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;

import io.opencelium.common.transport.CiphertextPlace;

/**
 * Encrypts and decrypts 1 secret of a run with the key of the run: core encrypts it for the job message, and the engine
 * decrypts it for a request. The associated data of the ciphertext has the run ID and the place of the secret, so a
 * ciphertext of another run or at another place does not decrypt.
 * <p>
 * This class is the only place with the form of a ciphertext: the IV, the encrypted secret and the tag, together as 1
 * Base64 text.
 */
public final class RunSecretCipher {

	private static final int IV_LENGTH = 12;

	private static final int TAG_LENGTH = 16;

	private static final SecureRandom RANDOM = new SecureRandom();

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
		byte[] iv = new byte[IV_LENGTH];
		RANDOM.nextBytes(iv);
		try {
			byte[] encrypted = AesGcm.cipher(Cipher.ENCRYPT_MODE, key, iv, associatedData(run, place))
				.doFinal(plaintext);
			return Base64.getEncoder()
				.encodeToString(ByteBuffer.allocate(IV_LENGTH + encrypted.length).put(iv).put(encrypted).array());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("AES-GCM is not available in this JVM.", ex);
		}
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
		byte[] bytes = bytesOf(ciphertext);
		if (bytes.length < IV_LENGTH + TAG_LENGTH) {
			throw new GeneralSecurityException("The text is too short for the ciphertext of a secret.");
		}
		return AesGcm.cipher(Cipher.DECRYPT_MODE, key, Arrays.copyOf(bytes, IV_LENGTH), associatedData(run, place))
			.doFinal(bytes, IV_LENGTH, bytes.length - IV_LENGTH);
	}

	/**
	 * Gives the size of a ciphertext before the encryption, for a limit.
	 *
	 * @param plaintextLength the number of bytes of the secret; 0 gives the shortest ciphertext
	 * @return the number of characters of the ciphertext
	 */
	public static long lengthOf(int plaintextLength) {
		return (IV_LENGTH + (long) plaintextLength + TAG_LENGTH + 2) / 3 * 4;
	}

	private static byte[] bytesOf(String ciphertext) throws GeneralSecurityException {
		try {
			return Base64.getDecoder().decode(ciphertext);
		}
		catch (IllegalArgumentException noBase64) {
			// No cause: its text shows a character of the ciphertext.
			throw new GeneralSecurityException("The text is no Base64, so it is no ciphertext of a secret.");
		}
	}

	/**
	 * A run ID has only letters and digits, so the second colon ends it, whatever text the place has. The key of the run
	 * also encrypts the full data of the run. The associated data of that encryption starts with a digit, so neither
	 * ciphertext decrypts as the other one.
	 */
	private static byte[] associatedData(String run, CiphertextPlace place) {
		return ("opencelium-run-secret:" + run + ":" + place.text()).getBytes(StandardCharsets.UTF_8);
	}

}
