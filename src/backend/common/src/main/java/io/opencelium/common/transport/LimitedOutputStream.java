package io.opencelium.common.transport;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Counts the bytes that a writer gives to another stream, and stops the writer at a limit. A small workflow can have much
 * data, for example when many nodes name 1 operation, so only the bytes themselves show the size.
 */
public final class LimitedOutputStream extends FilterOutputStream {

	private final long maxBytes;

	private long size;

	/** @param maxBytes the most bytes that the target gets; the write that goes above it gets a {@link LimitException} */
	public LimitedOutputStream(OutputStream target, long maxBytes) {
		super(target);
		this.maxBytes = maxBytes;
	}

	@Override
	public void write(int value) throws IOException {
		count(1);
		out.write(value);
	}

	@Override
	public void write(byte[] bytes, int from, int length) throws IOException {
		count(length);
		out.write(bytes, from, length);
	}

	public long size() {
		return size;
	}

	private void count(int bytes) throws LimitException {
		size += bytes;
		if (size > maxBytes) {
			throw new LimitException();
		}
	}

	/** The writer gave more bytes than the limit. */
	public static final class LimitException extends IOException {

		private LimitException() {
			super("The bytes are above the limit.");
		}

	}

}
