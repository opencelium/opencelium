package io.opencelium.core.secrets.keys;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.EdECPrivateKey;
import java.security.interfaces.XECPrivateKey;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.KeySpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.XECPrivateKeySpec;
import java.util.Arrays;

import javax.crypto.Cipher;

/**
 * 1 key pair of the job messages, in memory only. {@link #close()} zeroes the private key. The key pair holds the
 * bytes of its private key itself, because the key objects of the JDK cannot be zeroed. {@link #toString()} shows the
 * purpose and the version, never a key.
 */
final class JobMessageKeyPair implements AutoCloseable {

	/** Length in bytes of a private key of X25519 and of Ed25519. */
	static final int PRIVATE_KEY_LENGTH = 32;

	private final JobMessageKeyPurpose purpose;

	private final int version;

	private final PublicKey publicKey;

	private final byte[] privateKey;

	private boolean closed;

	/**
	 * Takes ownership of {@code privateKey}: the caller must not keep or reuse the array.
	 *
	 * @param privateKey the 32 bytes of the private key, without the bytes that a key format puts around them
	 */
	JobMessageKeyPair(JobMessageKeyPurpose purpose, int version, PublicKey publicKey, byte[] privateKey) {
		if (privateKey.length != PRIVATE_KEY_LENGTH) {
			throw new IllegalArgumentException("A private key of the job messages has " + PRIVATE_KEY_LENGTH
					+ " bytes, not " + privateKey.length + ".");
		}
		this.purpose = purpose;
		this.version = version;
		this.publicKey = publicKey;
		this.privateKey = privateKey;
	}

	/** Makes a new key pair with the algorithm of the purpose. */
	static JobMessageKeyPair generate(JobMessageKeyPurpose purpose, int version) {
		try {
			KeyPair generated = KeyPairGenerator.getInstance(purpose.algorithm()).generateKeyPair();
			return new JobMessageKeyPair(purpose, version, generated.getPublic(), bytesOf(generated.getPrivate()));
		}
		catch (GeneralSecurityException ex) {
			throw notAvailable(purpose, ex);
		}
	}

	JobMessageKeyPurpose purpose() {
		return purpose;
	}

	int version() {
		return version;
	}

	PublicKey publicKey() {
		return publicKey;
	}

	/**
	 * A new key object for one operation. Synchronized with {@link #close()}, so an operation that runs while core
	 * stops never gets a key that is partly zeroes.
	 *
	 * @throws IllegalStateException when the key pair is closed
	 */
	synchronized PrivateKey privateKey() {
		requireOpen();
		try {
			return KeyFactory.getInstance(purpose.algorithm()).generatePrivate(privateKeySpec());
		}
		catch (GeneralSecurityException ex) {
			throw notAvailable(purpose, ex);
		}
	}

	/**
	 * Encrypts the 32 bytes of the private key. The bytes go into the cipher here, so no caller gets them.
	 *
	 * @param cipher a cipher that is ready to encrypt
	 * @throws IllegalStateException when the key pair is closed
	 */
	synchronized byte[] encryptPrivateKey(Cipher cipher) throws GeneralSecurityException {
		requireOpen();
		return cipher.doFinal(privateKey);
	}

	@Override
	public synchronized void close() {
		closed = true;
		Arrays.fill(privateKey, (byte) 0);
	}

	@Override
	public String toString() {
		return "JobMessageKeyPair[purpose=" + purpose + ", version=" + version + "]";
	}

	private void requireOpen() {
		if (closed) {
			throw new IllegalStateException(this + " is closed.");
		}
	}

	private KeySpec privateKeySpec() {
		var curve = new NamedParameterSpec(purpose.algorithm());
		return switch (purpose) {
			case ENGINE -> new XECPrivateKeySpec(curve, privateKey);
			case SIGNATURE -> new EdECPrivateKeySpec(curve, privateKey);
		};
	}

	private static byte[] bytesOf(PrivateKey generated) {
		return switch (generated) {
			case XECPrivateKey engine -> engine.getScalar().orElseThrow();
			case EdECPrivateKey signature -> signature.getBytes().orElseThrow();
			default -> throw new IllegalStateException(
					"Not a private key of X25519 or Ed25519: " + generated.getAlgorithm());
		};
	}

	private static IllegalStateException notAvailable(JobMessageKeyPurpose purpose, GeneralSecurityException cause) {
		return new IllegalStateException(purpose.algorithm() + " is not available in this JVM.", cause);
	}

}
