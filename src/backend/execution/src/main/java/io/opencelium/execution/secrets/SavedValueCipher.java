package io.opencelium.execution.secrets;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;

public final class SavedValueCipher {

	private static final SecureRandom RANDOM = new SecureRandom();

	private final String run;

	private final RunKey key;

	public SavedValueCipher(String run, RunKey key) {
		this.run = run;
		this.key = key;
	}

	/// A later version of the engine must decrypt this form too: a change of it needs a new format number of the working
	/// file.
	public byte[] encrypt(long step, byte[] value) {
		byte[] iv = new byte[AesGcm.IV_LENGTH];
		RANDOM.nextBytes(iv);
		try {
			Cipher cipher = AesGcm.cipher(Cipher.ENCRYPT_MODE, key.secretKey(), iv, associatedData(step));
			byte[] encrypted = Arrays.copyOf(iv, AesGcm.IV_LENGTH + cipher.getOutputSize(value.length));
			cipher.doFinal(value, 0, value.length, encrypted, AesGcm.IV_LENGTH);
			return encrypted;
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("AES-GCM is not available in this JVM.", ex);
		}
	}

	/// Fails for bytes of another run, another step or another key, and for changed bytes.
	public byte[] decrypt(long step, byte[] encrypted) {
		try {
			Cipher cipher = AesGcm.cipher(Cipher.DECRYPT_MODE, key.secretKey(),
					Arrays.copyOf(encrypted, AesGcm.IV_LENGTH), associatedData(step));
			return cipher.doFinal(encrypted, AesGcm.IV_LENGTH, encrypted.length - AesGcm.IV_LENGTH);
		}
		catch (GeneralSecurityException ex) {
			// Without the cause: no text of it may reach a log line.
			throw new IllegalStateException("A saved value of the run did not decrypt.");
		}
	}

	/// Binds a ciphertext to its run and its step, so that it decrypts in no other place.
	private byte[] associatedData(long step) {
		return ("opencelium-saved-value:" + run + ":" + step).getBytes(StandardCharsets.UTF_8);
	}

}
