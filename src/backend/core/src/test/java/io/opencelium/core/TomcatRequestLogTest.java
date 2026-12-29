package io.opencelium.core;

import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Tomcat writes each request that it receives to its loggers below {@code org.apache.coyote} at the level DEBUG or
 * TRACE: the header {@code Authorization} with the session JWT, and the body, for example the password of a login. The
 * configuration of core keeps those loggers at INFO or higher, so a parent logger at a lower level, as an operator can
 * set it to search for a fault, writes no credential to the log. MockMvc has no Tomcat, so the request goes through
 * HTTP.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class TomcatRequestLogTest {

	private static final String PARENT_LOGGER = "org.apache";

	private static final String SUPPRESSION_TIME = "org.apache.juli.logging.UserDataHelper.SUPPRESSION_TIME";

	private static final Duration TIMEOUT = Duration.ofSeconds(60);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TomcatRequestLogTest.class, () -> dataDir);
	}

	@LocalServerPort
	int port;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	/**
	 * Tomcat writes only the first request that it refuses at INFO, and the next ones of 24 hours at DEBUG. With 0 it
	 * writes each one at INFO, so no case depends on the order of the cases.
	 */
	@BeforeAll
	static void writeEachRefusedRequestAtInfo() {
		System.setProperty(SUPPRESSION_TIME, "0");
	}

	@AfterAll
	static void writeRefusedRequestsAsBefore() {
		System.clearProperty(SUPPRESSION_TIME);
	}

	@BeforeEach
	void setTheParentLoggerToTrace() {
		logging.setLogLevel(PARENT_LOGGER, LogLevel.TRACE);
	}

	/** The log level belongs to the JVM, so it must not stay for the next test class. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(PARENT_LOGGER, null);
	}

	@Test
	void theLogHasNoHeaderAndNoBodyOfARequestWhenTheParentLoggerOfTomcatIsAtTrace(CapturedOutput output)
			throws Exception {
		String token = "Token-" + UUID.randomUUID();
		String password = "Password-" + UUID.randomUUID();
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth"))
			.timeout(TIMEOUT)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.header(HttpHeaders.CONTENT_TYPE, "application/json")
			.POST(HttpRequest.BodyPublishers
				.ofString("{\"username\": \"nobody\", \"password\": \"" + password + "\"}"))
			.build();

		try (HttpClient http = HttpClient.newHttpClient()) {
			HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

			assertThat(response.statusCode()).as("the status code").isEqualTo(401);
		}
		assertThat(output.getAll()).as("the log").doesNotContain(token).doesNotContain(password);
	}

	/** The HTTP client of the JDK refuses to send these requests, so the test writes them to a socket. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsWithAValue")
	void theLogAndTheResponseHaveNoValueOfABrokenRequestOrACookie(String name, String request, int status,
			CapturedOutput output) throws Exception {
		String value = "Value-" + UUID.randomUUID();

		String response = send(request.replace("VALUE", value));

		assertThat(response).as("the response").startsWith("HTTP/1.1 " + status).doesNotContain(value);
		assertThat(output.getAll()).as("the log").doesNotContain(value);
	}

	static Stream<Arguments> requestsWithAValue() {
		String version = " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n";
		String start = "GET /api/users/me" + version;
		return Stream.of(
				arguments("a login code before a character that a link must escape",
						"GET /api/auth/oidc/no-provider/callback?code=VALUE{" + version + "\r\n", 400),
				arguments("a session JWT before a control character",
						start + "Authorization: Bearer VALUE\u0001\r\n\r\n", 400),
				arguments("a session JWT in a header with a space before the colon",
						start + "Authorization : Bearer VALUE\r\n\r\n", 400),
				arguments("a session JWT in a broken line after a chunked body",
						"POST /api/auth" + version + "Content-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n"
								+ "2\r\n{}\r\n0\r\nAuthorization : Bearer VALUE\r\n\r\n",
						400),
				arguments("a cookie with a character that is not allowed", start + "Cookie: other=VALUE\"x\r\n\r\n", 401),
				arguments("the session cookie of another application", start + "Cookie: JSESSIONID=VALUE\r\n\r\n", 401));
	}

	private String send(String request) throws Exception {
		try (Socket socket = new Socket("localhost", port)) {
			socket.setSoTimeout((int) TIMEOUT.toMillis());
			socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
			return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

}
