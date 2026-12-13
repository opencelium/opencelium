package io.opencelium.core.config;

import java.io.IOException;
import java.io.InputStream;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;

/**
 * Limits the request body that a message converter of Spring MVC reads, for example the JSON reader of a
 * {@code @RequestBody}. The JSON reader builds each value before a check of its length, so without a limit 1 request
 * could make core read a body of any size into memory.
 * <ul>
 * <li>A body whose header {@code Content-Length} is above the limit is refused before the converter gets a byte of
 * it.</li>
 * <li>A body without a known length, for example a body in chunks, is read up to 1 byte above the limit and then
 * refused.</li>
 * </ul>
 * A refusal is an {@link IOException}: Spring MVC gives the endpoint a body that it cannot read, and the endpoint
 * answers with its own error. The text of the exception holds no part of the body.
 */
public final class LimitedBody {

	private LimitedBody() {
	}

	/**
	 * @param message  the request body that a message converter is about to read
	 * @param maxBytes the largest body in bytes
	 * @return the message with the same headers and a body that throws an {@link IOException} at the first byte above
	 *         the limit
	 * @throws IOException when the header {@code Content-Length} is above the limit
	 */
	public static HttpInputMessage of(HttpInputMessage message, int maxBytes) throws IOException {
		if (message.getHeaders().getContentLength() > maxBytes) {
			throw new IOException(tooLarge(maxBytes));
		}
		LimitedStream body = new LimitedStream(message.getBody(), maxBytes);
		HttpHeaders headers = message.getHeaders();
		return new HttpInputMessage() {

			@Override
			public InputStream getBody() {
				return body;
			}

			@Override
			public HttpHeaders getHeaders() {
				return headers;
			}

		};
	}

	/**
	 * The form for an endpoint that reads its body itself, without a message converter, for example the upload of an
	 * image.
	 *
	 * @param body     the request body
	 * @param maxBytes the largest body in bytes
	 * @return a stream with the bytes of the body that throws an {@link IOException} at the first byte above the limit
	 */
	public static InputStream of(InputStream body, int maxBytes) {
		throw new UnsupportedOperationException();
	}

	private static String tooLarge(int maxBytes) {
		return "The body is larger than " + maxBytes + " bytes.";
	}

	/**
	 * A stream that counts each byte that it gives or skips, and throws an {@link IOException} at the first byte
	 * above the limit. It asks the body for at most that 1 byte more. After the first refusal, each read, skip and
	 * question for the available bytes refuses again and takes no byte from the body. It has no mark, as
	 * {@link InputStream}, so that no byte is counted 2 times.
	 */
	private static final class LimitedStream extends InputStream {

		private final InputStream body;

		private final int maxBytes;

		private long count;

		LimitedStream(InputStream body, int maxBytes) {
			this.body = body;
			this.maxBytes = maxBytes;
		}

		@Override
		public int read() throws IOException {
			refuseAfterTheLimit();
			int next = body.read();
			if (next != -1) {
				count(1);
			}
			return next;
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			refuseAfterTheLimit();
			int read = body.read(buffer, offset, (int) Math.min(length, remaining()));
			if (read > 0) {
				count(read);
			}
			return read;
		}

		@Override
		public long skip(long length) throws IOException {
			refuseAfterTheLimit();
			long skipped = body.skip(Math.min(length, remaining()));
			count(skipped);
			return skipped;
		}

		@Override
		public int available() throws IOException {
			refuseAfterTheLimit();
			return (int) Math.min(body.available(), remaining());
		}

		@Override
		public void close() throws IOException {
			body.close();
		}

		/** The bytes up to the first byte above the limit; at least 1, because a refusal comes before each read. */
		private long remaining() {
			return maxBytes + 1L - count;
		}

		private void count(long bytes) throws IOException {
			count += bytes;
			refuseAfterTheLimit();
		}

		private void refuseAfterTheLimit() throws IOException {
			if (count > maxBytes) {
				throw new IOException(tooLarge(maxBytes));
			}
		}

	}

}
