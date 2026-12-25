package io.opencelium.execution.secrets;

import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-GCM with a 16-byte tag: the encryption of the data of a run, the same for core, which encrypts, and for the engine,
 * which decrypts.
 */
public final class AesGcm {

	private static final String TRANSFORMATION = "AES/GCM/NoPadding";

	private static final int TAG_BITS = 128;

	private AesGcm() {
	}

	/**
	 * @param mode           {@link Cipher#ENCRYPT_MODE} or {@link Cipher#DECRYPT_MODE}
	 * @param iv             12 bytes, which no second encryption with the same key uses
	 * @param associatedData the data that the ciphertext proves and does not hold
	 * @return a cipher that is ready for 1 text; its result for an encryption ends with the tag
	 * @throws GeneralSecurityException when the key or the IV does not fit the algorithm
	 */
	public static Cipher cipher(int mode, SecretKey key, byte[] iv, byte[] associatedData)
			throws GeneralSecurityException {
		Cipher cipher = Cipher.getInstance(TRANSFORMATION);
		cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
		cipher.updateAAD(associatedData);
		return cipher;
	}

}
