package io.opencelium.core.secrets.keys;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Arrays;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts and decrypts the private key of a key pair of the job messages with the system data key, with AES-256-GCM
 * and a new random 12-byte IV for each encryption. The purpose, the version and the public key are authenticated as
 * associated data, so a document with a changed purpose, version or public key does not decrypt.
 */
final class JobMessageKeyCipher {

	private static final int IV_LENGTH = 12;

	private static final int TAG_BITS = 128;

	private static final int CIPHERTEXT_LENGTH = JobMessageKeyPair.PRIVATE_KEY_LENGTH + TAG_BITS / 8;

	/** The X.509 form of a public key of X25519 or Ed25519: 12 bytes that name the algorithm, and the 32-byte key. */
	private static final int PUBLIC_KEY_LENGTH = 44;

	private static final String TRANSFORMATION = "AES/GCM/NoPadding";

	private final SecureRandom random = new SecureRandom();

	/** @param systemDek the 32-byte system data key; the caller zeroes it after use */
	EncryptedJobMessageKey encrypt(byte[] systemDek, JobMessageKeyPair keyPair, Instant createdAt) {
		byte[] iv = new byte[IV_LENGTH];
		random.nextBytes(iv);
		byte[] publicKey = keyPair.publicKey().getEncoded();
		try {
			Cipher cipher = cipher(Cipher.ENCRYPT_MODE, systemDek, iv, keyPair.purpose(), keyPair.version(), publicKey);
			return new EncryptedJobMessageKey(null, keyPair.purpose(), keyPair.version(), publicKey, iv,
					keyPair.encryptPrivateKey(cipher), createdAt);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("AES-GCM is not available in this JVM.", ex);
		}
	}

	/**
	 * @return the key pair; the caller closes it
	 * @throws WrongKeyException        when {@code systemDek} did not encrypt this private key, or the document was
	 *                                  changed
	 * @throws IllegalArgumentException when the document lacks fields or has fields of the wrong length
	 */
	JobMessageKeyPair decrypt(byte[] systemDek, EncryptedJobMessageKey stored) {
		requireComplete(stored);
		byte[] privateKey = decryptPrivateKey(systemDek, stored);
		try {
			return new JobMessageKeyPair(stored.purpose(), stored.version(), publicKeyOf(stored), privateKey);
		}
		catch (RuntimeException ex) {
			Arrays.fill(privateKey, (byte) 0);
			throw ex;
		}
	}

	/**
	 * Examines the form of the document, without a key.
	 *
	 * @throws IllegalArgumentException when the document lacks fields or has fields of the wrong length; the message
	 *                                  names the field and shows no content of it
	 */
	void requireComplete(EncryptedJobMessageKey stored) {
		if (stored.purpose() == null) {
			throw damaged(stored, "it has no purpose");
		}
		requireLength(stored, "publicKey", stored.publicKey(), PUBLIC_KEY_LENGTH);
		requireLength(stored, "iv", stored.iv(), IV_LENGTH);
		requireLength(stored, "ciphertext", stored.ciphertext(), CIPHERTEXT_LENGTH);
	}

	private static void requireLength(EncryptedJobMessageKey stored, String field, byte[] value, int length) {
		if (value == null || value.length != length) {
			throw damaged(stored, "its " + field + " is not " + length + " bytes");
		}
	}

	private static IllegalArgumentException damaged(EncryptedJobMessageKey stored, String problem) {
		return new IllegalArgumentException(
				"Stored key pair of the job messages " + stored + " is damaged: " + problem + ".");
	}

	private static byte[] decryptPrivateKey(byte[] systemDek, EncryptedJobMessageKey stored) {
		try {
			return cipher(Cipher.DECRYPT_MODE, systemDek, stored.iv(), stored.purpose(), stored.version(),
					stored.publicKey()).doFinal(stored.ciphertext());
		}
		catch (AEADBadTagException ex) {
			throw new WrongKeyException("The system data key cannot decrypt " + stored + ".", ex);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("AES-GCM is not available in this JVM.", ex);
		}
	}

	/** Called after the decryption only: it authenticates the bytes, so they are the public key that core stored. */
	private static PublicKey publicKeyOf(EncryptedJobMessageKey stored) {
		String algorithm = stored.purpose().algorithm();
		try {
			return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(stored.publicKey()));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(algorithm + " is not available in this JVM.", ex);
		}
	}

	private static Cipher cipher(int mode, byte[] systemDek, byte[] iv, JobMessageKeyPurpose purpose, int version,
			byte[] publicKey) throws GeneralSecurityException {
		Cipher cipher = Cipher.getInstance(TRANSFORMATION);
		cipher.init(mode, new SecretKeySpec(systemDek, "AES"), new GCMParameterSpec(TAG_BITS, iv));
		cipher.updateAAD(("opencelium-job-message-key:" + purpose.name() + ":" + version + ":")
				.getBytes(StandardCharsets.UTF_8));
		cipher.updateAAD(publicKey);
		return cipher;
	}

}
