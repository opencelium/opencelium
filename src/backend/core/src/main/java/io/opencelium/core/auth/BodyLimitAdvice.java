package io.opencelium.core.auth;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/**
 * Limits the request body that an endpoint of the authentication reads to {@value #MAX_BODY_BYTES} bytes, also an
 * endpoint that needs a session JWT or a login code. Each such body holds at most a few values of
 * {@value AuthError#MAX_LENGTH} characters, but the JSON reader builds each value before the check of its length, so
 * without this limit 1 request could make core read a body of any size into memory.
 * <ul>
 * <li>A body whose header {@code Content-Length} is above the limit is refused before any byte is read.</li>
 * <li>A body without a known length, for example a body in chunks, is read up to 1 byte above the limit and then
 * refused.</li>
 * </ul>
 * A refusal is an {@link IOException}: Spring MVC gives the endpoint a body that it cannot read, and the endpoint
 * answers with its own error of a body that is not valid and its own log line. The text of the exception holds no part
 * of the body.
 */
@ControllerAdvice(basePackageClasses = BodyLimitAdvice.class)
final class BodyLimitAdvice extends RequestBodyAdviceAdapter {

	/** The largest body in bytes that an endpoint of the authentication reads. */
	static final int MAX_BODY_BYTES = 8 * 1024;

	private static final String TOO_LARGE = "The body is larger than " + MAX_BODY_BYTES + " bytes.";

	/** Each body that an endpoint of the authentication reads, whatever its type and its converter. */
	@Override
	public boolean supports(MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) {
		return true;
	}

	/** @throws IOException when the header {@code Content-Length} is above the limit */
	@Override
	public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
		if (message.getHeaders().getContentLength() > MAX_BODY_BYTES) {
			throw new IOException(TOO_LARGE);
		}
		LimitedStream body = new LimitedStream(message.getBody());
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
	 * A stream that counts each byte that it gives or skips, and throws an {@link IOException} at the first byte
	 * above the limit. It asks the body for at most that 1 byte more. It has no mark, as {@link InputStream}, so that
	 * no byte is counted 2 times.
	 */
	private static final class LimitedStream extends InputStream {

		private final InputStream body;

		private long count;

		LimitedStream(InputStream body) {
			this.body = body;
		}

		@Override
		public int read() throws IOException {
			int next = body.read();
			if (next != -1) {
				count(1);
			}
			return next;
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			int read = body.read(buffer, offset, (int) Math.min(length, remaining()));
			if (read > 0) {
				count(read);
			}
			return read;
		}

		@Override
		public long skip(long length) throws IOException {
			long skipped = body.skip(Math.min(length, remaining()));
			count(skipped);
			return skipped;
		}

		@Override
		public int available() throws IOException {
			return (int) Math.min(body.available(), remaining());
		}

		@Override
		public void close() throws IOException {
			body.close();
		}

		/** The bytes up to the first byte above the limit; at least 1, because the count is never above the limit. */
		private long remaining() {
			return MAX_BODY_BYTES + 1L - count;
		}

		private void count(long bytes) throws IOException {
			count += bytes;
			if (count > MAX_BODY_BYTES) {
				throw new IOException(TOO_LARGE);
			}
		}

	}

}
