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
 * The form parameters of the body are gone, because the servlet container reads no body after a read of its stream. The
 * array of the filter is not copied, so that the filter can zero it after the request.
 */
final class ReadBodyRequest extends HttpServletRequestWrapper {

	private final byte[] body;

	private final int length;

	private BodyStream stream;

	private BufferedReader reader;

	ReadBodyRequest(HttpServletRequest request, byte[] body, int length) {
		super(request);
		Objects.checkFromIndexSize(0, length, body.length);
		this.body = body;
		this.length = length;
	}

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

	/** Without an encoding of the request, the reader uses UTF-8, the encoding of a JSON text. */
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

	private static final class BodyStream extends ServletInputStream {

		private final ByteArrayInputStream bytes;

		private ReadListener listener;

		/** {@code onAllDataRead} must not come while {@code onDataAvailable} still runs. */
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

		private void reportTheEnd() throws IOException {
			if (listener != null && !inDataAvailable && !endReported && isFinished()) {
				endReported = true;
				listener.onAllDataRead();
			}
		}

	}

}
