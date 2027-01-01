package io.opencelium.execution.secrets;

import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class AesGcm {

	static final int IV_LENGTH = 12;

	private static final String TRANSFORMATION = "AES/GCM/NoPadding";

	private static final int TAG_BITS = 128;

	private AesGcm() {
	}

	/**
	 * Each encryption with the same key needs a new {@code iv}: with a repeated one, AES-GCM protects neither the data
	 * nor the tag.
	 */
	public static Cipher cipher(int mode, SecretKey key, byte[] iv, byte[] associatedData)
			throws GeneralSecurityException {
		Cipher cipher = Cipher.getInstance(TRANSFORMATION);
		cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
		cipher.updateAAD(associatedData);
		return cipher;
	}

}
