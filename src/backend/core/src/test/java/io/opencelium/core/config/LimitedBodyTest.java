package io.opencelium.core.config;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

/**
 * A limited body gives at most the limit in bytes. A body whose header {@code Content-Length} is above the limit is
 * refused before a read; a body without a length is read up to 1 byte above the limit and then refused. Each refusal
 * is an {@link IOException}, which Spring MVC gives to the endpoint as a body that it cannot read. After the first
 * refusal, each read refuses again and takes no byte from the body. The form for a plain stream, for an endpoint
 * that reads its body itself, gives the same bytes and refuses at the same byte.
 */
class LimitedBodyTest {

	private static final int LIMIT = 100;

	@Test
	void ofThrowsIoExceptionWithoutAReadWhenTheContentLengthIsAboveTheLimit() {
		ByteArrayInputStream body = new ByteArrayInputStream(bytes(LIMIT + 1));
		HttpHeaders headers = new HttpHeaders();
		headers.setContentLength(LIMIT + 1);

		assertThatIOException().isThrownBy(() -> LimitedBody.of(message(body, headers), LIMIT));
		assertThat(body.available()).as("the bytes that nothing read").isEqualTo(LIMIT + 1);
	}

	@Test
	void bodyGivesEachByteWhenTheContentLengthIsTheLimit() throws IOException {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentLength(LIMIT);

		HttpInputMessage limited = LimitedBody.of(message(new ByteArrayInputStream(bytes(LIMIT)), headers), LIMIT);

		assertThat(limited.getBody().readAllBytes()).isEqualTo(bytes(LIMIT));
		assertThat(limited.getHeaders()).as("the headers").isEqualTo(headers);
	}

	@Test
	void bodyGivesEachByteWhenTheBodyWithoutALengthHasExactlyTheLimit() throws IOException {
		InputStream limited = limited(new ByteArrayInputStream(bytes(LIMIT)));

		assertThat(limited.readAllBytes()).isEqualTo(bytes(LIMIT));
	}

	@Test
	void bodyThrowsIoExceptionAfterAtMostOneByteAboveTheLimitWhenTheBodyWithoutALengthIsLarger() throws IOException {
		ByteArrayInputStream body = new ByteArrayInputStream(bytes(LIMIT + 1000));
		InputStream limited = limited(body);

		assertThatIOException().isThrownBy(limited::readAllBytes);
		assertThat(body.available()).as("the bytes that the limit did not read").isGreaterThanOrEqualTo(1000 - 1);
	}

	@Test
	void bodyThrowsIoExceptionAtTheFirstByteAboveTheLimitWhenItIsReadByteByByte() throws IOException {
		InputStream limited = limited(new ByteArrayInputStream(bytes(LIMIT + 1)));
		for (int i = 0; i < LIMIT; i++) {
			assertThat(limited.read()).as("the byte %d", i).isEqualTo('x');
		}

		assertThatIOException().isThrownBy(limited::read);
	}

	@Test
	void bodyCountsTheSkippedBytesWhenItSkips() throws IOException {
		InputStream limited = limited(new ByteArrayInputStream(bytes(LIMIT + 1)));
		assertThat(limited.skip(LIMIT)).as("the skipped bytes").isEqualTo(LIMIT);

		assertThatIOException().isThrownBy(limited::read);
	}

	@Test
	void bodyHasNoMarkSoThatNoByteIsReadTwice() throws IOException {
		InputStream limited = limited(new ByteArrayInputStream(bytes(1)));

		assertThat(limited.markSupported()).isFalse();
	}

	@Test
	void bodyKeepsRefusingWithoutAReadAfterTheFirstRefusal() throws IOException {
		ByteArrayInputStream body = new ByteArrayInputStream(bytes(LIMIT + 1000));
		InputStream limited = limited(body);
		assertThatIOException().as("the first refusal").isThrownBy(limited::readAllBytes);
		int left = body.available();

		assertThatIOException().as("a read of 1 byte").isThrownBy(limited::read);
		assertThatIOException().as("a read into an array").isThrownBy(() -> limited.read(new byte[10], 0, 10));
		assertThatIOException().as("a skip").isThrownBy(() -> limited.skip(10));
		assertThatIOException().as("the available bytes").isThrownBy(limited::available);
		assertThat(body.available()).as("the bytes that the reads after the refusal took").isEqualTo(left);
	}

	@Test
	void availableIsAtMostTheBytesUpToTheFirstByteAboveTheLimit() throws IOException {
		InputStream limited = limited(new ByteArrayInputStream(bytes(LIMIT + 1000)));
		assertThat(limited.available()).as("the available bytes before a read").isEqualTo(LIMIT + 1);

		limited.readNBytes(40);

		assertThat(limited.available()).as("the available bytes after a read of 40 bytes").isEqualTo(LIMIT + 1 - 40);
	}

	@Test
	void closeClosesTheBody() throws IOException {
		AtomicBoolean closed = new AtomicBoolean();
		InputStream body = new ByteArrayInputStream(bytes(1)) {

			@Override
			public void close() {
				closed.set(true);
			}

		};

		limited(body).close();

		assertThat(closed).as("the body is closed").isTrue();
	}

	/** The form for a plain stream, for an endpoint that reads its body itself. */
	@Test
	void ofAPlainStreamGivesEachByteWhenTheStreamHasExactlyTheLimit() throws IOException {
		InputStream limited = LimitedBody.of(new ByteArrayInputStream(bytes(LIMIT)), LIMIT);

		assertThat(limited.readAllBytes()).isEqualTo(bytes(LIMIT));
	}

	@Test
	void ofAPlainStreamThrowsIoExceptionAfterAtMostOneByteAboveTheLimitWhenTheStreamIsLarger() {
		ByteArrayInputStream body = new ByteArrayInputStream(bytes(LIMIT + 1000));
		InputStream limited = LimitedBody.of(body, LIMIT);

		assertThatIOException().isThrownBy(limited::readAllBytes);
		assertThat(body.available()).as("the bytes that the limit did not read").isGreaterThanOrEqualTo(1000 - 1);
	}

	private static InputStream limited(InputStream body) throws IOException {
		return LimitedBody.of(message(body, new HttpHeaders()), LIMIT).getBody();
	}

	private static HttpInputMessage message(InputStream body, HttpHeaders headers) {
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

	private static byte[] bytes(int size) {
		byte[] bytes = new byte[size];
		Arrays.fill(bytes, (byte) 'x');
		return bytes;
	}

}
