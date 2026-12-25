package io.opencelium.execution.secrets;

import java.util.Arrays;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * The key of 1 run, in memory only. Core makes a new one for each run, and it encrypts the data of the run.
 * {@link #close()} zeroes the key. The object holds the bytes of the key itself, because the key objects of the JDK cannot
 * be zeroed. {@link #toString()} never shows the key.
 */
public final class RunKey implements AutoCloseable {

	/** Length in bytes. */
	public static final int LENGTH = 32;

	private static final String ALGORITHM = "AES";

	private final byte[] material;

	private boolean closed;

	/**
	 * @param material the bytes of the key. The object keeps the array itself, and {@link #close()} zeroes it, so the
	 *                 caller must not change it, and must not use it after the close.
	 */
	public RunKey(byte[] material) {
		if (material.length != LENGTH) {
			throw new IllegalArgumentException("A key of a run has " + LENGTH + " bytes, not " + material.length + ".");
		}
		this.material = material;
	}

	/**
	 * Synchronized with {@link #close()}, so an operation that runs at the end of the run never gets a key that is partly
	 * zeroes.
	 *
	 * @return the key for AES with 256 bits: a new key object for 1 operation
	 * @throws IllegalStateException when the key is closed
	 */
	public synchronized SecretKey secretKey() {
		if (closed) {
			throw new IllegalStateException("The key of the run is closed.");
		}
		return new SecretKeySpec(material, ALGORITHM);
	}

	/** Zeroes the key. A second call does nothing more. */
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
