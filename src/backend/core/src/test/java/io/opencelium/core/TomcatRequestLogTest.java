package io.opencelium.core;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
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

/**
 * Tomcat writes each request that it receives to its loggers below {@code org.apache.coyote} at the level DEBUG or
 * TRACE: the header {@code Authorization} with the session JWT, and the body, for example the password of a login. The
 * configuration of core keeps those loggers at INFO, so a parent logger at a lower level, as an operator can set it to
 * search for a fault, writes no credential to the log. MockMvc has no Tomcat, so the request goes through HTTP.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class TomcatRequestLogTest {

	private static final String PARENT_LOGGER = "org.apache";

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

}
