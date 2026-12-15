package io.opencelium.core.invoker.check;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpServer;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.share.ShareService;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.UsernameLookup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * The check endpoint answers each file. A file that is safe and well-formed XML gets the status code 200 and the
 * check result {@code valid}; an unsafe file and a file that is not well-formed get the status code 200 and 1 error,
 * with its line number, element path, error code and fixed message; an error before the root element opens has no
 * element path. A body larger than the limit {@code invokers.max-size-mb} gets 413 {@code invoker-too-large}, with
 * and without the header {@code Content-Length}; a body of exactly the limit passes. The endpoint reads no byte of a
 * body whose header {@code Content-Length} is above the limit, and it stops the read of a body without a length near
 * the limit, so a large body does not fill the memory. A media type other than {@code application/xml} and
 * {@code text/xml} gets 415 {@code unsupported-media-type}, and an unexpected error of the check gets 500
 * {@code check-failed}. Each error response has the problem-details form with the field {@code code}, and no response
 * and no log line holds a value of the file.
 * <p>
 * A file with authentication steps is valid with each step and the text of each private item in its JSON form. The
 * check runs no step: a step whose URL points to a server gets no request. A file with a pagination is valid with the
 * pagination of its operation in its JSON form.
 * <p>
 * The slice has the endpoint and each component of the check, and a mock of the read of the settings that gives the
 * limit 1 MB. It has no security filter chain and no tenant: the full-application test logs in and changes the limit
 * through the settings API.
 */
@WebMvcTest(controllers = InvokerCheckController.class,
		// The application has no Spring Security user with a generated password, and the slice has none too.
		excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
		// The check has components that are not web components, and the slice has each of them.
		includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = "io\\.opencelium\\.core\\.invoker\\..*"),
		// The tenant filter needs the tenant runner, and the slice runs without filters.
		excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = "io\\.opencelium\\.core\\.tenant\\..*"))
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class InvokerCheckEndpointTest {

	private static final String PATH = "/api/invokers/check";

	private static final String MAX_SIZE = "invokers.max-size-mb";

	/** The limit of the slice, 1 MB: 1,048,576 bytes. */
	private static final int LIMIT_BYTES = 1_048_576;

	@MockitoBean
	SettingReader settings;

	/** The slice loads each bean of the package, also the invoker repository; the check reads no invoker. */
	@MockitoBean
	TenantDocuments tenantDocuments;

	/** The slice loads each bean of the package, also the invoker indexes, which create their index at the start. */
	@MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
	MongoTemplate mongo;

	/** The slice loads each bean of the package, also the invoker service, which reads the usernames of the owners. */
	@MockitoBean
	UsernameLookup users;

	/** The slice loads each bean of the package, also the invoker service, which asks the access control. */
	@MockitoBean
	ResourceAccess access;

	/** The slice loads each bean of the package, also the invoker service, which reads the icons of the invokers. */
	@MockitoBean
	SubjectIconService icons;

	/** The slice loads each bean of the package, also the access endpoints, which call the share service. */
	@MockitoBean
	ShareService shares;

	@Autowired
	MockMvcTester mvc;

	@BeforeEach
	void setTheLimitTo1Mb() {
		given(settings.integer(MAX_SIZE)).willReturn(1);
	}

	@Test
	void checkGivesStatus200WithOneSyntaxErrorWhenTheFileIsNotWellFormed(CapturedOutput output) {
		String element = InvokerFiles.marker();

		MvcTestResult check = check(MediaType.APPLICATION_XML, InvokerFiles.withWrongEndTag(element));

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.errors[0].line").isEqualTo(4);
		assertThat(check).bodyJson().extractingPath("$.errors[0].path").isEqualTo("/invoker/" + element);
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("syntax-error");
		assertThat(check).bodyJson().extractingPath("$.errors[0].message")
			.isEqualTo(CheckErrorCode.SYNTAX_ERROR.message());
		assertThat(output.getAll()).as("the log").doesNotContain(element);
	}

	@Test
	void checkGivesStatus200WithTheErrorOfTheDocumentTypeDefinitionWhenTheFileHasOne(CapturedOutput output) {
		String text = InvokerFiles.marker();

		MvcTestResult check = check(MediaType.APPLICATION_XML, InvokerFiles.withInternalEntity(text));

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(false);
		assertThat(check).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(check).bodyJson().extractingPath("$.errors[0].line").isEqualTo(2);
		assertThat(check).bodyJson().as("the element path before the root element opens")
			.doesNotHavePath("$.errors[0].path");
		assertThat(check).bodyJson().extractingPath("$.errors[0].code").isEqualTo("doctype-not-allowed");
		assertThat(check).bodyJson().extractingPath("$.errors[0].message")
			.isEqualTo(CheckErrorCode.DOCTYPE_NOT_ALLOWED.message());
		assertThat(check).bodyText().doesNotContain(text);
		assertThat(output.getAll()).as("the log").doesNotContain(text);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "application/xml", "text/xml", "application/xml;charset=UTF-8" })
	void checkGivesValidWhenTheFileIsSafeAndWellFormedXml(String mediaType) {
		MvcTestResult check = check(MediaType.parseMediaType(mediaType), InvokerFiles.example());

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
	}

	@Test
	void checkGivesValidWithEachStepAndTheTextOfEachPrivateItemWhenTheFileHasAuthenticationSteps() {
		MvcTestResult check = check(MediaType.APPLICATION_XML, InvokerFiles.authenticationExample());

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String validResult = "{ \"valid\": true, \"invoker\": " + InvokerFiles.authenticationExampleJsonForm() + " }";
		assertThat(check).bodyJson().isStrictlyEqualTo(validResult);
	}

	@Test
	void checkGivesValidWithThePaginationOfItsOperationWhenTheFileHasAPagination() {
		MvcTestResult check = check(MediaType.APPLICATION_XML, InvokerFiles.paginationExample());

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String validResult = "{ \"valid\": true, \"invoker\": " + InvokerFiles.paginationExampleJsonForm() + " }";
		assertThat(check).bodyJson().isStrictlyEqualTo(validResult);
	}

	/** The URL of each step points to a local server, which counts each request that it gets. */
	@Test
	void checkRunsNoAuthenticationStepWhenTheUrlOfEachStepPointsToALocalServer() throws IOException {
		AtomicInteger requests = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			requests.incrementAndGet();
			exchange.sendResponseHeaders(HttpStatus.OK.value(), -1);
			exchange.close();
		});
		server.start();
		try {
			String stepUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/oauth2/token";
			String file = InvokerFiles.authenticationExample()
				.replace("url=\"{url}/oauth2/token\"", "url=\"" + stepUrl + "\"");

			MvcTestResult check = check(MediaType.APPLICATION_XML, file);

			assertThat(check).hasStatusOk();
			assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
			assertThat(check).bodyJson().extractingPath("$.invoker.authentication[0].request.url").isEqualTo(stepUrl);
			assertThat(check).bodyJson().extractingPath("$.invoker.authentication[1].request.url").isEqualTo(stepUrl);
			assertThat(requests).as("the requests that the server of the steps got").hasValue(0);
		}
		finally {
			server.stop(0);
		}
	}

	@Test
	void checkGivesInvokerTooLargeAndReadsNoByteOfTheBodyWhenTheContentLengthIsOneByteAboveTheLimit() {
		CountedCheck request = CountedCheck.withLength(InvokerFiles.exampleOfSize(LIMIT_BYTES + 1));

		MvcTestResult check = mvc.perform(request);

		LoginRequests.assertProblem(check, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
		assertThat(request.readBytes()).as("the bytes of the body that the endpoint read").isZero();
	}

	@Test
	void checkGivesTheCheckResultOfTheWholeFileWhenTheContentLengthIsTheLimit() {
		byte[] file = InvokerFiles.exampleOfSize(LIMIT_BYTES);

		MvcTestResult check = mvc.post().uri(PATH).contentType(MediaType.APPLICATION_XML)
			.header(HttpHeaders.CONTENT_LENGTH, file.length).content(file).exchange();

		assertThat(check).hasStatusOk();
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
	}

	@Test
	void checkGivesInvokerTooLargeWhenTheBodyWithoutALengthIsOneByteAboveTheLimit() {
		MvcTestResult check = mvc.perform(CountedCheck.withoutLength(InvokerFiles.exampleOfSize(LIMIT_BYTES + 1)));

		LoginRequests.assertProblem(check, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
	}

	@Test
	void checkGivesInvokerTooLargeAndStopsTheReadNearTheLimitWhenTheBodyWithoutALengthIsThreeTimesTheLimit() {
		CountedCheck request = CountedCheck.withoutLength(InvokerFiles.exampleOfSize(3 * LIMIT_BYTES));

		MvcTestResult check = mvc.perform(request);

		LoginRequests.assertProblem(check, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
		assertThat(request.readBytes()).as("the bytes of the body that the endpoint read")
			.isLessThan(2L * LIMIT_BYTES);
	}

	@Test
	void checkGivesTheCheckResultOfTheWholeFileWhenTheBodyWithoutALengthIsTheLimit() {
		MvcTestResult check = mvc.perform(CountedCheck.withoutLength(InvokerFiles.exampleOfSize(LIMIT_BYTES)));

		assertThat(check).hasStatusOk();
		assertThat(check).bodyJson().extractingPath("$.valid").isEqualTo(true);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "text/plain", "application/json", "application/octet-stream" })
	void checkGivesUnsupportedMediaTypeWhenTheMediaTypeIsNotXml(String mediaType) {
		MvcTestResult check = check(MediaType.parseMediaType(mediaType), InvokerFiles.example());

		LoginRequests.assertProblem(check, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	@Test
	void checkGivesUnsupportedMediaTypeWhenTheRequestHasNoMediaType() {
		MvcTestResult check = mvc.post().uri(PATH).content(InvokerFiles.example()).exchange();

		LoginRequests.assertProblem(check, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	/**
	 * A read of the limit that fails is an unexpected error of the check. Its exception holds a value of the file in
	 * its message, as a message of the XML parser can: the response and the log line name only the class of the
	 * exception.
	 */
	@Test
	void checkGivesCheckFailedWithoutAValueOfTheFileWhenTheCheckFailsUnexpectedly(CapturedOutput output) {
		String element = InvokerFiles.marker();
		given(settings.integer(MAX_SIZE))
			.willThrow(new IllegalStateException("The element " + element + " has no value."));

		MvcTestResult check = check(MediaType.APPLICATION_XML, InvokerFiles.withWrongEndTag(element));

		LoginRequests.assertProblem(check, HttpStatus.INTERNAL_SERVER_ERROR, "check-failed");
		assertThat(check).bodyText().doesNotContain(element);
		assertThat(output.getAll()).as("the log").contains(IllegalStateException.class.getSimpleName())
			.doesNotContain(element);
	}

	private MvcTestResult check(MediaType mediaType, String file) {
		return mvc.post().uri(PATH).contentType(mediaType).content(file).exchange();
	}

	/**
	 * A check of an XML file whose body counts the bytes that the endpoint reads from it. With a known length, the
	 * request has the header {@code Content-Length}. Without a length, it is a body in chunks: the request has no
	 * header {@code Content-Length} and gives the length -1, so the endpoint finds the size of the body only when it
	 * reads the body.
	 */
	private static final class CountedCheck extends AbstractMockHttpServletRequestBuilder<CountedCheck> {

		private final boolean lengthKnown;

		private final AtomicLong readBytes = new AtomicLong();

		private CountedCheck(byte[] file, boolean lengthKnown) {
			super(HttpMethod.POST);
			this.lengthKnown = lengthKnown;
			uri(PATH);
			contentType(MediaType.APPLICATION_XML);
			if (lengthKnown) {
				header(HttpHeaders.CONTENT_LENGTH, file.length);
			}
			else {
				header(HttpHeaders.TRANSFER_ENCODING, "chunked");
			}
			content(file);
		}

		static CountedCheck withLength(byte[] file) {
			return new CountedCheck(file, true);
		}

		static CountedCheck withoutLength(byte[] file) {
			return new CountedCheck(file, false);
		}

		/** The number of bytes of the body that the endpoint read or skipped. */
		long readBytes() {
			return readBytes.get();
		}

		@Override
		protected MockHttpServletRequest createServletRequest(ServletContext servletContext) {
			return new MockHttpServletRequest(servletContext) {

				private ServletInputStream body;

				@Override
				public int getContentLength() {
					return lengthKnown ? super.getContentLength() : -1;
				}

				@Override
				public long getContentLengthLong() {
					return getContentLength();
				}

				@Override
				public ServletInputStream getInputStream() {
					if (body == null) {
						body = new CountingBody(getContentAsByteArray(), readBytes);
					}
					return body;
				}

				@Override
				public BufferedReader getReader() {
					return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
				}

			};
		}

	}

	/** The body of a request that counts each byte that a reader takes from it, also with a skip. */
	private static final class CountingBody extends ServletInputStream {

		private final ByteArrayInputStream bytes;

		private final AtomicLong readBytes;

		CountingBody(byte[] content, AtomicLong readBytes) {
			this.bytes = new ByteArrayInputStream(content);
			this.readBytes = readBytes;
		}

		@Override
		public int read() {
			int value = bytes.read();
			if (value >= 0) {
				readBytes.incrementAndGet();
			}
			return value;
		}

		@Override
		public int read(byte[] buffer, int offset, int length) {
			int count = bytes.read(buffer, offset, length);
			if (count > 0) {
				readBytes.addAndGet(count);
			}
			return count;
		}

		@Override
		public long skip(long count) {
			long skipped = bytes.skip(count);
			readBytes.addAndGet(skipped);
			return skipped;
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

		/** The endpoint reads the body in the thread of the request, so the body has no read listener. */
		@Override
		public void setReadListener(ReadListener readListener) {
			throw new UnsupportedOperationException("The body of the test has no read listener.");
		}

	}

}
