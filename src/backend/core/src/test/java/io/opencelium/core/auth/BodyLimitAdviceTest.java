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
 * An endpoint of the authentication reads a body of at most 8192 bytes. A body above the limit is an
 * {@link IOException}, which Spring MVC gives to the endpoint as a body that it cannot read.
 */
class BodyLimitAdviceTest {

	private static final int LIMIT = 8192;

	private final BodyLimitAdvice advice = new BodyLimitAdvice();

	@Test
	void beforeBodyReadThrowsIoExceptionWhenTheContentLengthIsOneByteAboveTheLimit() {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentLength(LIMIT + 1);

		assertThatIOException().isThrownBy(() -> limited(bytes(LIMIT + 1), headers));
	}

	@Test
	void bodyThrowsIoExceptionWhenTheBodyWithoutALengthIsOneByteAboveTheLimit() throws IOException {
		InputStream limited = limited(bytes(LIMIT + 1), new HttpHeaders()).getBody();

		assertThatIOException().isThrownBy(limited::readAllBytes);
	}

	@Test
	void bodyGivesEachByteWhenTheBodyHasExactlyTheLimit() throws IOException {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentLength(LIMIT);

		assertThat(limited(bytes(LIMIT), headers).getBody().readAllBytes()).isEqualTo(bytes(LIMIT));
	}

	private HttpInputMessage limited(byte[] body, HttpHeaders headers) throws IOException {
		HttpInputMessage message = new HttpInputMessage() {

			@Override
			public InputStream getBody() {
				return new ByteArrayInputStream(body);
			}

			@Override
			public HttpHeaders getHeaders() {
				return headers;
			}

		};
		return advice.beforeBodyRead(message, null, Object.class, JacksonJsonHttpMessageConverter.class);
	}

	private static byte[] bytes(int size) {
		byte[] bytes = new byte[size];
		Arrays.fill(bytes, (byte) 'x');
		return bytes;
	}

}
