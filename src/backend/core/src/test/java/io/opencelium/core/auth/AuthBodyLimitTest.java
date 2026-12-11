package io.opencelium.core.auth;

import java.io.ByteArrayInputStream;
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
import java.util.Arrays;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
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
 * An endpoint of the authentication reads a JSON body of at most 8192 bytes, also an endpoint that needs a session
 * JWT. A larger body gets the answer of the endpoint to a body that is not valid, the status code 400 and the error
 * {@code bad-request}, before the endpoint reads the whole body: no caller can make core read a large body into
 * memory. A body whose header {@code Content-Length} is above the limit is refused before a read, and a body in chunks
 * after at most 1 byte above the limit. A body of exactly the limit gets the same answer as a small body.
 * <p>
 * The test runs the application on a random port with Tomcat, so that a body goes in chunks without a length and a
 * body can stay incomplete. The login of the default admin gives the session JWT through MockMvc, and the requests of
 * the test go through HTTP. Each request has a time limit, so a request that waits for the rest of its body fails the
 * test.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class AuthBodyLimitTest {

	private static final int LIMIT = 8192;

	/** The length that an incomplete request announces: far more than the part that the test sends. */
	private static final int ANNOUNCED_LENGTH = 64 * 1_048_576;

	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	/** A valid end-of-TOTP body; the default admin has TOTP off, so its answer is no session and no change. */
	private static final String DISABLE_BODY = "{\"password\": \"Wrong-Password-1\", \"code\": \"123456\"}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AuthBodyLimitTest.class, () -> dataDir);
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

	/** Each body is valid for its endpoint except for its size: the spaces stand after the start of the object. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = {
			"/api/auth            | false | {\"username\": \"nobody\", \"password\": \"Wrong-Password-1\"}",
			"/api/auth/totp/login | false | {\"totpChallenge\": \"none\", \"code\": \"123456\"}",
			"/api/auth/totp/confirm | true | {\"code\": \"123456\"}",
			"/api/auth/totp/disable | true | {\"password\": \"Wrong-Password-1\", \"code\": \"123456\"}" })
	void requestGivesBadRequestWhenTheBodyIsOneByteAboveTheLimit(String path, boolean withSessionJwt, String body) {
		HttpResponse<String> response = post(path, withSessionJwt ? sessionJwt : null, padded(body, LIMIT + 1),
				false);

		assertProblem(response, HttpStatus.BAD_REQUEST, "bad-request");
	}

	@Test
	void disableGivesBadRequestWhenTheBodyInChunksIsOneByteAboveTheLimit() {
		HttpResponse<String> response = post(LoginRequests.TOTP_DISABLE_PATH, sessionJwt,
				padded(DISABLE_BODY, LIMIT + 1), true);

		assertProblem(response, HttpStatus.BAD_REQUEST, "bad-request");
	}

	@Test
	void disableGivesTheAnswerOfASmallBodyWhenTheBodyHasExactlyTheLimit() {
		HttpResponse<String> small = post(LoginRequests.TOTP_DISABLE_PATH, sessionJwt,
				DISABLE_BODY.getBytes(StandardCharsets.US_ASCII), false);
		assertThat(codeOf(small)).as("the error code of the small body").isNotEqualTo("bad-request");

		HttpResponse<String> withLength = post(LoginRequests.TOTP_DISABLE_PATH, sessionJwt, padded(DISABLE_BODY, LIMIT),
				false);
		HttpResponse<String> inChunks = post(LoginRequests.TOTP_DISABLE_PATH, sessionJwt, padded(DISABLE_BODY, LIMIT),
				true);

		assertProblem(withLength, HttpStatus.valueOf(small.statusCode()), codeOf(small));
		assertProblem(inChunks, HttpStatus.valueOf(small.statusCode()), codeOf(small));
	}

	/**
	 * The request announces a large body and sends only a small part of it. When core reads the body before it
	 * refuses the request, the request waits for the rest and gets no response.
	 */
	@Test
	void disableGivesBadRequestWithoutTheRestOfTheBodyWhenTheAnnouncedLengthIsAboveTheLimit() throws IOException {
		String head = "POST %s HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
				+ "Authorization: Bearer %s\r\nContent-Length: %d\r\n\r\n";

		assertThat(incompleteRequest(head.formatted(LoginRequests.TOTP_DISABLE_PATH, sessionJwt, ANNOUNCED_LENGTH),
				1024, false)).as("the status line of the response").startsWith("HTTP/1.1 400");
	}

	/**
	 * The request sends 1 chunk 1 byte above the limit and never ends its body. When core reads the whole body before
	 * it refuses the request, the request waits for the end and gets no response.
	 */
	@Test
	void disableGivesBadRequestWithoutTheEndOfTheBodyWhenTheBodyInChunksGoesAboveTheLimit() throws IOException {
		String head = "POST %s HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
				+ "Authorization: Bearer %s\r\nTransfer-Encoding: chunked\r\n\r\n%x\r\n";

		assertThat(incompleteRequest(head.formatted(LoginRequests.TOTP_DISABLE_PATH, sessionJwt, LIMIT + 1),
				LIMIT + 1, true)).as("the status line of the response").startsWith("HTTP/1.1 400");
	}

	/**
	 * Writes the head of a request and the start of a JSON value of the given size, which never ends.
	 *
	 * @param endOfChunk {@code true} to end the chunk of the body, but not the body
	 * @return the status line of the response
	 */
	private String incompleteRequest(String head, int size, boolean endOfChunk) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(Math.toIntExact(TIMEOUT.toMillis()));
			OutputStream out = socket.getOutputStream();
			out.write(head.getBytes(StandardCharsets.US_ASCII));
			out.write(("{\"password\": \"" + "x".repeat(size - 14)).getBytes(StandardCharsets.US_ASCII));
			if (endOfChunk) {
				out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
			}
			out.flush();
			return statusLine(socket.getInputStream());
		}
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
			.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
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
		assertThat(codeOf(response)).as("the error code").isEqualTo(code);
	}

	private static String codeOf(HttpResponse<String> response) {
		return JsonPath.read(response.body(), "$.code");
	}

	/**
	 * @param json  a JSON object in ASCII
	 * @param bytes the size of the body, at least the size of the JSON object
	 * @return the JSON object with spaces after its first character, so that the body has exactly the number of bytes
	 *         and its last byte is the end of the object
	 */
	private static byte[] padded(String json, int bytes) {
		byte[] text = json.getBytes(StandardCharsets.US_ASCII);
		assertThat(text.length).as("the size of the JSON object").isLessThanOrEqualTo(bytes);
		byte[] body = new byte[bytes];
		body[0] = text[0];
		Arrays.fill(body, 1, bytes - text.length + 1, (byte) ' ');
		System.arraycopy(text, 1, body, bytes - text.length + 1, text.length - 1);
		return body;
	}

	private static String statusLine(InputStream in) throws IOException {
		StringBuilder line = new StringBuilder();
		try {
			for (int next = in.read(); next != -1 && next != '\r'; next = in.read()) {
				line.append((char) next);
			}
		}
		catch (SocketTimeoutException e) {
			fail("no response within %s: core waits for the rest of the body", TIMEOUT);
		}
		return line.toString();
	}

}
