package io.opencelium.core.auth.session;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Objects;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/**
 * A request whose body a filter read already: the stream or the reader of the request gives the bytes that the filter
 * read, from the start. As with the servlet container, the request has 1 stream and 1 reader, and it gives only 1 of
 * the 2. The form parameters of the body are gone, because the servlet container reads no body after a read of its
 * stream; the parameters of the query stay.
 * <p>
 * The request keeps the array of the filter without a copy, so the filter can zero the array after the request.
 */
final class ReadBodyRequest extends HttpServletRequestWrapper {

	private final byte[] body;

	private final int length;

	private BodyStream stream;

	private BufferedReader reader;

	/**
	 * @param request the request whose stream the filter read
	 * @param body    the array with the bytes of the body at its start
	 * @param length  the number of bytes of the body in the array
	 */
	ReadBodyRequest(HttpServletRequest request, byte[] body, int length) {
		super(request);
		Objects.checkFromIndexSize(0, length, body.length);
		this.body = body;
		this.length = length;
	}

	/** @throws IllegalStateException when the reader of the request was given before */
	@Override
	public ServletInputStream getInputStream() {
		if (reader != null) {
			throw new IllegalStateException("The reader of the request was given before.");
		}
		if (stream == null) {
			stream = new BodyStream(new ByteArrayInputStream(body, 0, length));
		}
		return stream;
	}

	/**
	 * Without an encoding of the request, the reader uses UTF-8, the encoding of a JSON text.
	 *
	 * @throws UnsupportedEncodingException when the encoding of the request is not known
	 * @throws IllegalStateException        when the stream of the request was given before
	 */
	@Override
	public BufferedReader getReader() throws UnsupportedEncodingException {
		if (stream != null) {
			throw new IllegalStateException("The stream of the request was given before.");
		}
		if (reader == null) {
			reader = new BufferedReader(
					new InputStreamReader(new ByteArrayInputStream(body, 0, length), charset(getCharacterEncoding())));
		}
		return reader;
	}

	private static Charset charset(String encoding) throws UnsupportedEncodingException {
		if (encoding == null) {
			return StandardCharsets.UTF_8;
		}
		try {
			return Charset.forName(encoding);
		}
		catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
			throw new UnsupportedEncodingException(encoding);
		}
	}

	/**
	 * A stream of bytes in memory. Each byte is ready at once, so a read listener gets {@code onDataAvailable} at once,
	 * and {@code onAllDataRead} 1 time, when the last byte was read.
	 */
	private static final class BodyStream extends ServletInputStream {

		private final ByteArrayInputStream bytes;

		private ReadListener listener;

		/** {@code true} while the listener runs {@code onDataAvailable}: the end is reported after it returns. */
		private boolean inDataAvailable;

		private boolean endReported;

		BodyStream(ByteArrayInputStream bytes) {
			this.bytes = bytes;
		}

		@Override
		public int read() throws IOException {
			int next = bytes.read();
			reportTheEnd();
			return next;
		}

		@Override
		public int read(byte[] buffer, int offset, int count) throws IOException {
			int read = bytes.read(buffer, offset, count);
			reportTheEnd();
			return read;
		}

		@Override
		public int available() {
			return bytes.available();
		}

		@Override
		public boolean isFinished() {
			return bytes.available() == 0;
		}

		@Override
		public boolean isReady() {
			return true;
		}

		/**
		 * @throws NullPointerException  when the listener is {@code null}
		 * @throws IllegalStateException when the stream has a listener already
		 */
		@Override
		public void setReadListener(ReadListener listener) {
			Objects.requireNonNull(listener, "listener");
			if (this.listener != null) {
				throw new IllegalStateException("The stream has a read listener already.");
			}
			this.listener = listener;
			try {
				if (!isFinished()) {
					inDataAvailable = true;
					try {
						listener.onDataAvailable();
					}
					finally {
						inDataAvailable = false;
					}
				}
				reportTheEnd();
			}
			catch (IOException | RuntimeException e) {
				listener.onError(e);
			}
		}

		/** Gives the listener the end of the body 1 time, when it read the last byte. */
		private void reportTheEnd() throws IOException {
			if (listener != null && !inDataAvailable && !endReported && isFinished()) {
				endReported = true;
				listener.onAllDataRead();
			}
		}

	}

}
