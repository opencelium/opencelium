package io.opencelium.common.transport;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

public final class LimitedOutputStream extends FilterOutputStream {

	private final long maxBytes;

	private long size;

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

	public static final class LimitException extends IOException {

		private LimitException() {
			super("The bytes are above the limit.");
		}

	}

}
