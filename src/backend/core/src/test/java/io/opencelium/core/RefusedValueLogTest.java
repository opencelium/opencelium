package io.opencelium.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;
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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Spring and Tomcat write a value of a body or of a header that core refuses, and the URL of a request with its query,
 * to some of their loggers at the level DEBUG or TRACE. The value can be a password, a credential or a session JWT, and
 * the query of the answer of an IdP has the one-time code of the login. The configuration of core keeps those loggers
 * at INFO, so a parent logger at a lower level, as an operator can set it to search for a fault, writes no such value
 * to the log. Each request goes through HTTP, because MockMvc has no Tomcat and a dispatcher servlet of its own.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RefusedValueLogTest {

	private static final String SPRING = "org.springframework";

	private static final String APACHE = "org.apache";

	/** The place of the value in a path or a body. */
	private static final String VALUE = "VALUE";

	private static final Duration TIMEOUT = Duration.ofSeconds(60);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RefusedValueLogTest.class, () -> dataDir);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	@BeforeEach
	void setTheParentLoggersToTrace() {
		logging.setLogLevel(SPRING, LogLevel.TRACE);
		logging.setLogLevel(APACHE, LogLevel.TRACE);
	}

	/** The log level belongs to the JVM, so it must not stay for the next test class. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(SPRING, null);
		logging.setLogLevel(APACHE, null);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsWithAValue")
	void theLogHasNoValueOfTheRequestWhenTheParentLoggersOfSpringAndTomcatAreAtTrace(String request, String method,
			String path, String mediaType, String body, int status, CapturedOutput output) throws Exception {
		String sessionJwt = LoginRequests.logInANewUser(mvc, tenantRunner, documents).sessionJwt();
		// Letters and digits only: the JSON parser quotes a text without quotes up to the first other character.
		String value = "Value" + UUID.randomUUID().toString().replace("-", "");

		HttpResponse<String> response = send(sessionJwt, method, path.replace(VALUE, value), mediaType,
				body.replace(VALUE, value));

		assertThat(response.statusCode()).as("the status code").isEqualTo(status);
		assertThat(output.getAll().lines()).as("the log lines of Spring at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("o.s."));
		assertThat(output.getAll()).as("the log").doesNotContain(value).doesNotContain(sessionJwt);
	}

	static Stream<Arguments> requestsWithAValue() {
		String json = "application/json";
		return Stream.of(
				arguments("a login with a password without quotes", "POST", "/api/auth", json,
						"{\"username\": \"nobody\", \"password\": VALUE}", 400),
				arguments("a login with a password that is too long", "POST", "/api/auth", json,
						"{\"username\": \"nobody\", \"password\": \"VALUE" + "x".repeat(300) + "\"}", 400),
				arguments("a change of the own password without quotes", "PUT", "/api/users/me/password", json,
						"{\"currentPassword\": VALUE}", 400),
				arguments("a connector credential without quotes", "PATCH", "/api/connectors/no-key/values",
						"application/merge-patch+json", "{\"values\": {\"apiKey\": VALUE}}", 400),
				arguments("the answer of an IdP with a code", "GET", "/api/auth/oidc/no-provider/callback?code=VALUE",
						json, "", 302));
	}

	/**
	 * A session JWT with 1 more character, as a copy and paste can add it, is refused, and the text of the refusal has
	 * the full header. The session JWT without that character is valid, so it must not be in the log. The HTTP client of
	 * the JDK cannot send such a character, so the test writes the request to a socket.
	 */
	@Test
	void theLogHasNoSessionJwtWhenTheHeaderHasACharacterThatIsNotAllowed(CapturedOutput output) throws Exception {
		String sessionJwt = LoginRequests.logInANewUser(mvc, tenantRunner, documents).sessionJwt();
		String request = "GET /api/users/me HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
				+ "Authorization: Bearer " + sessionJwt + "\u200B\r\n\r\n";

		String statusLine;
		try (Socket socket = new Socket("localhost", port)) {
			socket.setSoTimeout((int) TIMEOUT.toMillis());
			socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
			statusLine = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
				.readLine();
		}

		assertThat(statusLine).as("the status line").startsWith("HTTP/1.1 400");
		assertThat(output.getAll()).as("the log").doesNotContain(sessionJwt);
	}

	/** Each request has the header with the session JWT, also a request that needs none, so the log could show it. */
	private HttpResponse<String> send(String sessionJwt, String method, String path, String mediaType, String body)
			throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
			.timeout(TIMEOUT)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType)
			.method(method, body.isEmpty() ? HttpRequest.BodyPublishers.noBody()
					: HttpRequest.BodyPublishers.ofString(body))
			.build();
		try (HttpClient http = HttpClient.newHttpClient()) {
			return http.send(request, HttpResponse.BodyHandlers.ofString());
		}
	}

}
