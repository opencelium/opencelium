package io.opencelium.core.config.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

/**
 * A message converter of Spring MVC reads at most 1 MB of a request body for an endpoint of any feature. A feature
 * with a lower limit of its own keeps it.
 */
class RequestBodyLimitAdviceTest {

	private static final int LIMIT = 1_048_576;

	private final RequestBodyLimitAdvice advice = new RequestBodyLimitAdvice();

	@Test
	void beforeBodyReadThrowsIoExceptionWithoutAReadWhenTheContentLengthIsAbove1Mb() {
		LargeBody body = new LargeBody();
		HttpHeaders headers = new HttpHeaders();
		headers.setContentLength(LIMIT + 1L);

		assertThatIOException().isThrownBy(() -> limited(body, headers));
		assertThat(body.given).as("the bytes that the body gave").isZero();
	}

	@Test
	void bodyThrowsIoExceptionAfterAtMostOneByteAbove1MbWhenTheBodyHasNoLength() throws IOException {
		LargeBody body = new LargeBody();
		InputStream limited = limited(body, new HttpHeaders()).getBody();

		assertThatIOException().isThrownBy(() -> limited.transferTo(OutputStream.nullOutputStream()));
		assertThat(body.given).as("the bytes that the body gave").isEqualTo(LIMIT + 1L);
	}

	/**
	 * Spring MVC gives the body of an endpoint of a feature, which has no limit of its own, through the advice: a body
	 * 1 byte above the limit is a body that the endpoint cannot read, and a body of exactly the limit reaches it.
	 */
	@Test
	void endpointWithoutALimitOfItsOwnGetsABodyOfAtMost1Mb() {
		MockMvcTester mvc = MockMvcTester.create(MockMvcBuilders.standaloneSetup(new Probe())
			.setCustomHandlerMapping(ProbeMapping::new)
			.setControllerAdvice(new RequestBodyLimitAdvice())
			.build());

		assertThat(mvc.post().uri(Probe.PATH).contentType(MediaType.TEXT_PLAIN).content(text(LIMIT + 1)))
			.as("the answer to a body 1 byte above the limit").hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(mvc.post().uri(Probe.PATH).contentType(MediaType.TEXT_PLAIN).content(text(LIMIT)))
			.as("the answer to a body of exactly the limit").hasStatusOk().hasBodyTextEqualTo(String.valueOf(LIMIT));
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

	private static byte[] text(int size) {
		byte[] text = new byte[size];
		Arrays.fill(text, (byte) 'x');
		return text;
	}

	/**
	 * An endpoint with a body and no limit of its own, which answers with the length of the body. It has no stereotype
	 * annotation, so that no component scan of an application test finds it; {@link ProbeMapping} maps it.
	 */
	static final class Probe {

		static final String PATH = "/probe";

		@PostMapping(PATH)
		@ResponseBody
		String take(@RequestBody String body) {
			return String.valueOf(body.length());
		}

	}

	/** The handler mapping of Spring MVC for {@link Probe} alone, which has no {@code @Controller}. */
	private static final class ProbeMapping extends RequestMappingHandlerMapping {

		@Override
		protected boolean isHandler(Class<?> beanType) {
			return beanType == Probe.class;
		}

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
