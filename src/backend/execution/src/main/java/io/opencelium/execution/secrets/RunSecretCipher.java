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
 * An engine of another version must decrypt this form too: a change of it needs a new {@code JobMessageParts.FORMAT}.
 */
public final class RunSecretCipher {

	private static final int TAG_LENGTH = 16;

	private static final SecureRandom RANDOM = new SecureRandom();

	private RunSecretCipher() {
	}

	/** The caller must zero {@code plaintext}. */
	public static String encrypt(SecretKey key, String run, CiphertextPlace place, byte[] plaintext) {
		byte[] iv = new byte[AesGcm.IV_LENGTH];
		RANDOM.nextBytes(iv);
		try {
			byte[] encrypted = AesGcm.cipher(Cipher.ENCRYPT_MODE, key, iv, associatedData(run, place))
				.doFinal(plaintext);
			return Base64.getEncoder()
				.encodeToString(ByteBuffer.allocate(AesGcm.IV_LENGTH + encrypted.length).put(iv).put(encrypted).array());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("AES-GCM is not available in this JVM.", ex);
		}
	}

	/** The caller must zero the result. */
	public static byte[] decrypt(SecretKey key, String run, CiphertextPlace place, String ciphertext)
			throws GeneralSecurityException {
		byte[] bytes = bytesOf(ciphertext);
		if (bytes.length < AesGcm.IV_LENGTH + TAG_LENGTH) {
			throw new GeneralSecurityException("The text is too short for the ciphertext of a secret.");
		}
		return AesGcm.cipher(Cipher.DECRYPT_MODE, key, Arrays.copyOf(bytes, AesGcm.IV_LENGTH), associatedData(run, place))
			.doFinal(bytes, AesGcm.IV_LENGTH, bytes.length - AesGcm.IV_LENGTH);
	}

	public static long lengthOf(int plaintextLength) {
		return (AesGcm.IV_LENGTH + (long) plaintextLength + TAG_LENGTH + 2) / 3 * 4;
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
	 * Binds a ciphertext to its run and its place. A run ID has only letters and digits, so the second colon ends it.
	 * The data of the run has the same key, but its associated data starts with a digit, so neither ciphertext decrypts
	 * as the other one.
	 */
	private static byte[] associatedData(String run, CiphertextPlace place) {
		return ("opencelium-run-secret:" + run + ":" + place.text()).getBytes(StandardCharsets.UTF_8);
	}

}
