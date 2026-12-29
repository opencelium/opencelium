package io.opencelium.execution.secrets;

import java.util.Arrays;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

public final class RunKey implements AutoCloseable {

	public static final int LENGTH = 32;

	private static final String ALGORITHM = "AES";

	/** The bytes and no {@link SecretKeySpec}: its {@code destroy()} zeroes nothing and throws an exception. */
	private final byte[] material;

	private boolean closed;

	/**
	 * {@link #close()} zeroes {@code material} itself. The caller must not change the array, and must not use it after
	 * the close.
	 */
	public RunKey(byte[] material) {
		if (material.length != LENGTH) {
			throw new IllegalArgumentException("A key of a run has " + LENGTH + " bytes, not " + material.length + ".");
		}
		this.material = material;
	}

	/**
	 * Synchronized with {@link #close()}: an operation at the end of the run must not get a key that is partly zeroes.
	 */
	public synchronized SecretKey secretKey() {
		if (closed) {
			throw new IllegalStateException("The key of the run is closed.");
		}
		return new SecretKeySpec(material, ALGORITHM);
	}

	@Override
	public synchronized void close() {
		closed = true;
		Arrays.fill(material, (byte) 0);
	}

	@Override
	public String toString() {
		return "RunKey[]";
	}

}
