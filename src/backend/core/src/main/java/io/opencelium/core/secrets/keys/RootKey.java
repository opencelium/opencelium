package io.opencelium.core.secrets.keys;

import java.util.Arrays;
import java.util.Objects;

import javax.crypto.spec.SecretKeySpec;

public final class RootKey implements AutoCloseable {

	public static final int LENGTH = 32;

	public static final String INITIAL_ID = "k-01";

	private final String id;

	private final RootKeySource source;

	private final byte[] material;

	private volatile boolean closed;

	/** Takes ownership of {@code material}: the caller must not keep or reuse the array. */
	RootKey(String id, RootKeySource source, byte[] material) {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(source, "source");
		if (material.length != LENGTH) {
			throw new IllegalArgumentException("A root key has " + LENGTH + " bytes, not " + material.length + ".");
		}
		this.id = id;
		this.source = source;
		this.material = material;
	}

	public String id() {
		return id;
	}

	public RootKeySource source() {
		return source;
	}

	/** Synchronized with {@link #close()}: a wrap while core stops must not get a key that is partly zeroes. */
	synchronized SecretKeySpec secretKey() {
		if (closed) {
			throw new IllegalStateException(this + " is closed.");
		}
		return new SecretKeySpec(material, "AES");
	}

	@Override
	public synchronized void close() {
		closed = true;
		Arrays.fill(material, (byte) 0);
	}

	@Override
	public String toString() {
		return "RootKey[" + id + "]";
	}

}
