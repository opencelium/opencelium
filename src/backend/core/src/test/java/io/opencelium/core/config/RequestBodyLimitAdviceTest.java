package io.opencelium.core.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

/**
 * A message converter of Spring MVC reads at most 20 MB of a request body for an endpoint of any feature, the size of
 * the largest multipart request. A feature with a lower limit of its own keeps it.
 */
class RequestBodyLimitAdviceTest {

	private static final int LIMIT = 20 * 1_048_576;

	private final RequestBodyLimitAdvice advice = new RequestBodyLimitAdvice();

	@Test
	void beforeBodyReadThrowsIoExceptionWithoutAReadWhenTheContentLengthIsAbove20Mb() {
		LargeBody body = new LargeBody();
		HttpHeaders headers = new HttpHeaders();
		headers.setContentLength(LIMIT + 1L);

		assertThatIOException().isThrownBy(() -> limited(body, headers));
		assertThat(body.given).as("the bytes that the body gave").isZero();
	}

	@Test
	void bodyThrowsIoExceptionAfterAtMostOneByteAbove20MbWhenTheBodyHasNoLength() throws IOException {
		LargeBody body = new LargeBody();
		InputStream limited = limited(body, new HttpHeaders()).getBody();

		assertThatIOException().isThrownBy(() -> limited.transferTo(OutputStream.nullOutputStream()));
		assertThat(body.given).as("the bytes that the body gave").isEqualTo(LIMIT + 1L);
	}

	/** The annotation names no package, no type and no annotation, so the advice applies to each controller. */
	@Test
	void adviceAppliesToTheControllersOfEachFeature() {
		ControllerAdvice scope = RequestBodyLimitAdvice.class.getAnnotation(ControllerAdvice.class);

		assertThat(scope).as("the annotation of the advice").isNotNull();
		assertThat(scope.value()).as("the packages").isEmpty();
		assertThat(scope.basePackages()).as("the packages").isEmpty();
		assertThat(scope.basePackageClasses()).as("the classes of the packages").isEmpty();
		assertThat(scope.assignableTypes()).as("the types").isEmpty();
		assertThat(scope.annotations()).as("the annotations").isEmpty();
	}

	private HttpInputMessage limited(InputStream body, HttpHeaders headers) throws IOException {
		HttpInputMessage message = new HttpInputMessage() {

			@Override
			public InputStream getBody() {
				return body;
			}

			@Override
			public HttpHeaders getHeaders() {
				return headers;
			}

		};
		return advice.beforeBodyRead(message, null, Object.class, JacksonJsonHttpMessageConverter.class);
	}

	/** A body of 1 MB above the limit that counts the bytes that it gives, without an array of its size. */
	private static final class LargeBody extends InputStream {

		private static final long SIZE = LIMIT + 1_048_576L;

		private long given;

		@Override
		public int read() {
			if (given == SIZE) {
				return -1;
			}
			given++;
			return 'x';
		}

		@Override
		public int read(byte[] buffer, int offset, int length) {
			if (given == SIZE) {
				return -1;
			}
			int read = (int) Math.min(length, SIZE - given);
			given += read;
			return read;
		}

	}

}
