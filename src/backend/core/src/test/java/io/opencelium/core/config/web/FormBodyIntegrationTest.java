package io.opencelium.core.config.web;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Tomcat reads a form body of a POST request of at most 8192 bytes, and the answer to a form that Tomcat cannot read
 * holds no part of it. Spring MVC asks Tomcat for the form fields of a form body before it gives the body to the JSON
 * reader, so Tomcat reads the form body first.
 * <ul>
 * <li>A larger form body gets the status code 413 and the error {@code body-too-large}, with a length and in chunks.
 * A form body that announces a larger length gets the answer without the rest of the body.</li>
 * <li>A form body of exactly the limit gets the answer of the endpoint to a body that is not JSON.</li>
 * <li>A form value with a broken escape gets 400 and {@code bad-request}. The text of that refusal of Tomcat holds the
 * name and the value of the field, for example a password, and neither the response nor the log holds it.</li>
 * <li>Each refusal writes 1 log line and no stack trace.</li>
 * </ul>
 * The test sets the property of Spring Boot for the form limit of Tomcat to 2 MB: no configuration raises the limit.
 * The test runs the application on a random port with Tomcat, because MockMvc reads no form body. Each request has a
 * time limit, so a request that waits for the rest of its body fails the test.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class FormBodyIntegrationTest {

	private static final int LIMIT = 8192;

	/** The length that an incomplete request announces: far more than the part that the test sends. */
	private static final int ANNOUNCED_LENGTH = 64 * 1_048_576;

	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	/** The value of a form field with a broken escape; the test looks for its start in the log. */
	private static final String SECRET = "Secret-Value-1";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, FormBodyIntegrationTest.class, () -> dataDir);
		registry.add("server.tomcat.max-http-form-post-size", () -> "2MB");
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	private String sessionJwt;

	@BeforeEach
	void logInAsTheDefaultAdmin() {
		sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
	}

	@ParameterizedTest(name = "in chunks: {0}")
	@ValueSource(booleans = { false, true })
	void formBodyOneByteAboveTheLimitGetsBodyTooLargeWithOneLogLine(boolean inChunks, CapturedOutput output) {
		HttpResponse<String> response = post(LoginRequests.TOTP_DISABLE_PATH, sessionJwt, form(LIMIT + 1), inChunks);

		assertProblem(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(output).as("the log").contains("refused with the code body-too-large")
			.doesNotContain("InvalidParameterException");
	}

	@Test
	void formBodyOfExactlyTheLimitGetsTheAnswerOfTheEndpointToABodyThatIsNotJson() {
		HttpResponse<String> response = post(LoginRequests.TOTP_DISABLE_PATH, sessionJwt, form(LIMIT), false);

		assertProblem(response, HttpStatus.BAD_REQUEST, "bad-request");
	}

	/**
	 * The request announces a large form body and sends only a small part of it. When Tomcat reads the body before it
	 * refuses the request, the request waits for the rest and gets no response.
	 */
	@Test
	void formBodyThatAnnouncesALengthAboveTheLimitGetsBodyTooLargeWithoutTheRestOfTheBody() throws IOException {
		String head = "POST %s HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/x-www-form-urlencoded\r\n"
				+ "Authorization: Bearer %s\r\nContent-Length: %d\r\n\r\n";

		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(Math.toIntExact(TIMEOUT.toMillis()));
			OutputStream out = socket.getOutputStream();
			out.write(head.formatted(LoginRequests.TOTP_DISABLE_PATH, sessionJwt, ANNOUNCED_LENGTH)
				.getBytes(StandardCharsets.US_ASCII));
			out.write(form(1024));
			out.flush();

			assertThat(responseUntil(socket.getInputStream(), "\"body-too-large\"")).as("the response")
				.startsWith("HTTP/1.1 413");
		}
	}

	/** The login needs no session JWT, so any caller can send such a form. */
	@Test
	void formLoginWithABrokenEscapeGetsBadRequestAndTheLogHoldsNoValue(CapturedOutput output) {
		byte[] form = ("username=admin&password=" + SECRET + "%zz").getBytes(StandardCharsets.US_ASCII);

		HttpResponse<String> response = post(LoginRequests.LOGIN_PATH, null, form, false);

		assertProblem(response, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(response.body()).as("the response").doesNotContain(SECRET);
		assertThat(output).as("the log").contains("refused with the code bad-request").doesNotContain(SECRET)
			.doesNotContain("InvalidParameterException");
	}

	/**
	 * @param sessionJwt the bearer token, or {@code null} for a request without one
	 * @param inChunks   {@code true} to send the body without the header {@code Content-Length}
	 */
	private HttpResponse<String> post(String path, String sessionJwt, byte[] body, boolean inChunks) {
		HttpRequest.BodyPublisher publisher = inChunks
				? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))
				: HttpRequest.BodyPublishers.ofByteArray(body);
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
			.timeout(TIMEOUT)
			.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE)
			.POST(publisher);
		if (sessionJwt != null) {
			request.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt);
		}
		try {
			return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		}
		catch (IOException e) {
			throw new AssertionError("the request to " + path + " failed", e);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError("the request to " + path + " was interrupted", e);
		}
	}

	/** The response is an error in the problem-details form with the status code and the error code. */
	private static void assertProblem(HttpResponse<String> response, HttpStatus status, String code) {
		assertThat(response.statusCode()).as("the status code").isEqualTo(status.value());
		assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).as("the media type")
			.hasValueSatisfying(type -> assertThat(MediaType.parseMediaType(type)
				.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue());
		assertThat((String) JsonPath.read(response.body(), "$.code")).as("the error code").isEqualTo(code);
	}

	/** @return a form body of exactly the number of bytes, with a password and a code */
	private static byte[] form(int bytes) {
		String start = "code=123456&password=";
		return (start + "x".repeat(bytes - start.length())).getBytes(StandardCharsets.US_ASCII);
	}

	/**
	 * Reads the response until it holds the text. It does not read to the end of the stream, because the server can
	 * still wait for the rest of the body of the request.
	 */
	private static String responseUntil(InputStream in, String text) throws IOException {
		ByteArrayOutputStream response = new ByteArrayOutputStream();
		try {
			for (int next = in.read(); next != -1; next = in.read()) {
				response.write(next);
				if (response.toString(StandardCharsets.US_ASCII).endsWith(text)) {
					break;
				}
			}
		}
		catch (SocketTimeoutException e) {
			fail("no response with %s within %s: core waits for the rest of the body; the response so far: %s", text,
					TIMEOUT, response.toString(StandardCharsets.US_ASCII));
		}
		return response.toString(StandardCharsets.US_ASCII);
	}

}
