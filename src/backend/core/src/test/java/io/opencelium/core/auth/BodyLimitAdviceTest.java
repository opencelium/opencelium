package io.opencelium.core.auth;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

/**
 * An endpoint of the authentication reads a body of at most 8192 bytes. A body whose header {@code Content-Length} is
 * above the limit is refused before a read; a body without a length is read up to 1 byte above the limit and then
 * refused. Each refusal is an {@link IOException}, which Spring MVC gives to the endpoint as a body that it cannot
 * read.
 */
class BodyLimitAdviceTest {

	private static final int LIMIT = 8192;

	private final BodyLimitAdvice advice = new BodyLimitAdvice();

	@Test
	void beforeBodyReadThrowsIoExceptionWithoutAReadWhenTheContentLengthIsAboveTheLimit() {
		ByteArrayInputStream body = new ByteArrayInputStream(bytes(LIMIT + 1));
		HttpHeaders headers = new HttpHeaders();
		headers.setContentLength(LIMIT + 1);

		assertThatIOException().isThrownBy(() -> limited(message(body, headers)));
		assertThat(body.available()).as("the bytes that nothing read").isEqualTo(LIMIT + 1);
	}

	@Test
	void bodyGivesEachByteWhenTheContentLengthIsTheLimit() throws IOException {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentLength(LIMIT);

		HttpInputMessage limited = limited(message(new ByteArrayInputStream(bytes(LIMIT)), headers));

		assertThat(limited.getBody().readAllBytes()).isEqualTo(bytes(LIMIT));
		assertThat(limited.getHeaders()).as("the headers").isEqualTo(headers);
	}

	@Test
	void bodyGivesEachByteWhenTheBodyWithoutALengthHasExactlyTheLimit() throws IOException {
		HttpInputMessage limited = limited(message(new ByteArrayInputStream(bytes(LIMIT)), new HttpHeaders()));

		assertThat(limited.getBody().readAllBytes()).isEqualTo(bytes(LIMIT));
	}

	@Test
	void bodyThrowsIoExceptionAfterAtMostOneByteAboveTheLimitWhenTheBodyWithoutALengthIsLarger() throws IOException {
		ByteArrayInputStream body = new ByteArrayInputStream(bytes(LIMIT + 1000));
		InputStream limited = limited(message(body, new HttpHeaders())).getBody();

		assertThatIOException().isThrownBy(limited::readAllBytes);
		assertThat(body.available()).as("the bytes that the limit did not read").isGreaterThanOrEqualTo(1000 - 1);
	}

	@Test
	void bodyThrowsIoExceptionAtTheFirstByteAboveTheLimitWhenItIsReadByteByByte() throws IOException {
		InputStream limited = limited(message(new ByteArrayInputStream(bytes(LIMIT + 1)), new HttpHeaders()))
			.getBody();
		for (int i = 0; i < LIMIT; i++) {
			assertThat(limited.read()).as("the byte %d", i).isEqualTo('x');
		}

		assertThatIOException().isThrownBy(limited::read);
	}

	@Test
	void bodyCountsTheSkippedBytesWhenItSkips() throws IOException {
		InputStream limited = limited(message(new ByteArrayInputStream(bytes(LIMIT + 1)), new HttpHeaders()))
			.getBody();
		assertThat(limited.skip(LIMIT)).as("the skipped bytes").isEqualTo(LIMIT);

		assertThatIOException().isThrownBy(limited::read);
	}

	@Test
	void bodyHasNoMarkSoThatNoByteIsReadTwice() throws IOException {
		InputStream limited = limited(message(new ByteArrayInputStream(bytes(1)), new HttpHeaders())).getBody();

		assertThat(limited.markSupported()).isFalse();
	}

	private HttpInputMessage limited(HttpInputMessage message) throws IOException {
		return advice.beforeBodyRead(message, null, Object.class, JacksonJsonHttpMessageConverter.class);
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
