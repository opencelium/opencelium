package io.opencelium.core.auth.session;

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
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * An endpoint that needs no session JWT takes a body of at most 8192 bytes. The main security filter chain refuses a
 * larger body with the status code 413 and the error {@code body-too-large}, before the endpoint reads it: a caller
 * without a token must not make core read a large body into memory. A body with the header {@code Content-Length}
 * above the limit is refused before core reads any byte of it, and a body in chunks is refused after at most 1 byte
 * above the limit. A body of exactly the limit reaches its endpoint unchanged, also in chunks. The limit applies only
 * to the open endpoints: a body in chunks to an endpoint that needs a session JWT gets the answer to a request without
 * a token before any read, and a multipart body above the limit to an open endpoint keeps the refusal of a multipart
 * request.
 * <p>
 * The test runs the application on a random port with Tomcat, so that a body goes in chunks without a length and a
 * body can stay incomplete. The open endpoints come from the application, so a new open endpoint is in the test
 * without a change of it.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class OpenEndpointBodyLimitTest {

	private static final int LIMIT = 8192;

	/** The length that an incomplete request announces: far more than the part that the test sends. */
	private static final int ANNOUNCED_LENGTH = 64 * 1_048_576;

	/** The time limit of each request: a request that waits for the rest of its body fails the test. */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OpenEndpointBodyLimitTest.class, () -> dataDir);
	}

	@LocalServerPort
	int port;

	@Autowired
	List<OpenEndpoint> openEndpoints;

	@Test
	void requestGivesBodyTooLargeWhenAnOpenEndpointGetsABodyOneByteAboveTheLimit() {
		assertThat(openEndpoints).as("the open endpoints").isNotEmpty().allSatisfy(endpoint -> {
			HttpResponse<String> response = send(endpoint.method().name(), concrete(endpoint.path()),
					MediaType.APPLICATION_JSON_VALUE, wrongLogin(LIMIT + 1), false);

			assertProblem(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
			assertThat(response.headers().firstValue(HttpHeaders.WWW_AUTHENTICATE)).as("the challenge").isEmpty();
		});
	}

	@Test
	void loginGivesBodyTooLargeWhenTheBodyInChunksIsOneByteAboveTheLimit() {
		HttpResponse<String> response = send("POST", LoginRequests.LOGIN_PATH, MediaType.APPLICATION_JSON_VALUE,
				wrongLogin(LIMIT + 1), true);

		assertProblem(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
	}

	@Test
	void loginGivesInvalidCredentialsWhenTheBodyHasExactlyTheLimit() {
		HttpResponse<String> response = send("POST", LoginRequests.LOGIN_PATH, MediaType.APPLICATION_JSON_VALUE,
				wrongLogin(LIMIT), false);

		assertProblem(response, HttpStatus.UNAUTHORIZED, "invalid-credentials");
	}

	@Test
	void loginGivesInvalidCredentialsWhenTheBodyInChunksHasExactlyTheLimit() {
		HttpResponse<String> response = send("POST", LoginRequests.LOGIN_PATH, MediaType.APPLICATION_JSON_VALUE,
				wrongLogin(LIMIT), true);

		assertProblem(response, HttpStatus.UNAUTHORIZED, "invalid-credentials");
	}

	@Test
	void loginGivesUnsupportedMediaTypeWhenAMultipartBodyIsAboveTheLimit() {
		HttpResponse<String> response = send("POST", LoginRequests.LOGIN_PATH, "multipart/form-data; boundary=oc",
				wrongLogin(LIMIT + 1), false);

		assertProblem(response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	/**
	 * The request announces a large body and sends only a small part of it. When core reads the body before it
	 * refuses the request, the request waits for the rest and gets no response.
	 */
	@Test
	void loginGivesBodyTooLargeWithoutTheRestOfTheBodyWhenTheAnnouncedLengthIsAboveTheLimit() throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(Math.toIntExact(TIMEOUT.toMillis()));
			OutputStream out = socket.getOutputStream();
			out.write(("POST %s HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
					+ "Content-Length: %d\r\n\r\n").formatted(LoginRequests.LOGIN_PATH, ANNOUNCED_LENGTH)
				.getBytes(StandardCharsets.US_ASCII));
			out.write(("{\"username\": \"" + "x".repeat(1024)).getBytes(StandardCharsets.US_ASCII));
			out.flush();

			assertThat(statusLine(socket.getInputStream())).as("the status line of the response")
				.startsWith("HTTP/1.1 413");
		}
	}

	/**
	 * The request sends 1 chunk 1 byte above the limit and never ends its body. When core reads the whole body before
	 * it refuses the request, the request waits for the end and gets no response.
	 */
	@Test
	void loginGivesBodyTooLargeWithoutTheEndOfTheBodyWhenTheBodyInChunksGoesAboveTheLimit() throws IOException {
		String head = "POST %s HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
				+ "Transfer-Encoding: chunked\r\n\r\n%x\r\n";

		assertThat(stalledChunk(head.formatted(LoginRequests.LOGIN_PATH, LIMIT + 1), LIMIT + 1))
			.as("the status line of the response").startsWith("HTTP/1.1 413");
	}

	/**
	 * The limit does not read the body of a request to an endpoint that needs a session JWT: the request without a
	 * token gets 401 at once, also when its body in chunks never ends.
	 */
	@Test
	void requestGets401WithoutTheEndOfTheBodyWhenAnEndpointWithASessionJwtGetsABodyInChunks() throws IOException {
		String head = "PATCH /api/settings HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
				+ "Transfer-Encoding: chunked\r\n\r\n%x\r\n";

		assertThat(stalledChunk(head.formatted(1024), 1024)).as("the status line of the response")
			.startsWith("HTTP/1.1 401");
	}

	/**
	 * Writes the head of a request in chunks and 1 chunk of the given size, without the last chunk, so that the body
	 * never ends.
	 *
	 * @return the status line of the response
	 */
	private String stalledChunk(String head, int chunkSize) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(Math.toIntExact(TIMEOUT.toMillis()));
			OutputStream out = socket.getOutputStream();
			out.write(head.getBytes(StandardCharsets.US_ASCII));
			out.write(("{\"username\": \"" + "x".repeat(chunkSize - 14)).getBytes(StandardCharsets.US_ASCII));
			out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
			out.flush();
			return statusLine(socket.getInputStream());
		}
	}

	/**
	 * @param inChunks {@code true} to send the body without the header {@code Content-Length}
	 */
	private HttpResponse<String> send(String method, String path, String mediaType, byte[] body, boolean inChunks) {
		HttpRequest.BodyPublisher publisher = inChunks
				? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))
				: HttpRequest.BodyPublishers.ofByteArray(body);
		try {
			return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.timeout(TIMEOUT)
				.header(HttpHeaders.CONTENT_TYPE, mediaType)
				.method(method, publisher)
				.build(), HttpResponse.BodyHandlers.ofString());
		}
		catch (IOException e) {
			throw new AssertionError("the request " + method + " " + path + " failed", e);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError("the request " + method + " " + path + " was interrupted", e);
		}
	}

	/** The response is an error in the problem-details form with the status code and the error code. */
	private static void assertProblem(HttpResponse<String> response, HttpStatus status, String code) {
		assertThat(response.statusCode()).as("the status code").isEqualTo(status.value());
		assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).as("the media type")
			.hasValueSatisfying(type -> assertThat(MediaType.parseMediaType(type)
				.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue());
		assertThat((Integer) JsonPath.read(response.body(), "$.status")).as("the status in the body")
			.isEqualTo(status.value());
		assertThat((String) JsonPath.read(response.body(), "$.code")).as("the error code").isEqualTo(code);
	}

	/**
	 * A login body of a user that does not exist, with spaces between the 2 fields up to the size. The last byte of the
	 * body is the end of the JSON object, so a body that loses a byte on its way is no valid login body.
	 */
	private static byte[] wrongLogin(int bytes) {
		byte[] start = ("{\"username\": \"nobody-" + UUID.randomUUID() + "\",").getBytes(StandardCharsets.US_ASCII);
		byte[] end = "\"password\": \"Wrong-Password-1\"}".getBytes(StandardCharsets.US_ASCII);
		assertThat(start.length + end.length).as("the size of the JSON object").isLessThanOrEqualTo(bytes);
		byte[] body = new byte[bytes];
		System.arraycopy(start, 0, body, 0, start.length);
		Arrays.fill(body, start.length, bytes - end.length, (byte) ' ');
		System.arraycopy(end, 0, body, bytes - end.length, end.length);
		return body;
	}

	/** The path of an open endpoint with a value for each path variable. */
	private static String concrete(String path) {
		return path.replaceAll("\\{[^}]+}", "any");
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
