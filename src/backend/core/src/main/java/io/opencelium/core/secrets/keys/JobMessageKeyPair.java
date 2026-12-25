package io.opencelium.core.secrets.keys;

import java.security.PrivateKey;
import java.security.PublicKey;

/**
 * 1 key pair of the job messages, in memory only. {@link #close()} zeroes the private key. The key pair holds the
 * bytes of its private key itself, because the key objects of the JDK cannot be zeroed.
 */
final class JobMessageKeyPair implements AutoCloseable {

	private final JobMessageKeyPurpose purpose;

	private final int version;

	private final PublicKey publicKey;

	private final byte[] privateKey;

	/**
	 * Takes ownership of {@code privateKey}: the caller must not keep or reuse the array.
	 *
	 * @param privateKey the 32 bytes of the private key, without the bytes that a key format puts around them
	 */
	JobMessageKeyPair(JobMessageKeyPurpose purpose, int version, PublicKey publicKey, byte[] privateKey) {
		this.purpose = purpose;
		this.version = version;
		this.publicKey = publicKey;
		this.privateKey = privateKey;
	}

	/** Makes a new key pair with the algorithm of the purpose. */
	static JobMessageKeyPair generate(JobMessageKeyPurpose purpose, int version) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	PublicKey publicKey() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/** @throws IllegalStateException when the key pair is closed */
	PrivateKey privateKey() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	@Override
	public void close() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
