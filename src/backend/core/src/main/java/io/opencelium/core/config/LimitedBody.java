package io.opencelium.core.config;

import java.io.IOException;
import java.io.InputStream;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;

public final class LimitedBody {

	private LimitedBody() {
	}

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

	public static InputStream of(InputStream body, int maxBytes) {
		return new LimitedStream(body, maxBytes);
	}

	private static String tooLarge(int maxBytes) {
		return "The body is larger than " + maxBytes + " bytes.";
	}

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

		/** Never 0, because a refusal comes first: a reader could ask forever after a read of 0 bytes. */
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
