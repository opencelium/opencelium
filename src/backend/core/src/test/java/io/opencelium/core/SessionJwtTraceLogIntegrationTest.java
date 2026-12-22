package io.opencelium.core;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.method.HandlerMethod;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Spring writes each argument of an endpoint method to the log at the level TRACE. An endpoint that reads a header of
 * the request takes only that header, so the session JWT of the header {@code Authorization} is in no log line. The
 * test sends 1 request to each endpoint that reads the header {@code If-Match}, {@code Content-Type} or
 * {@code Content-Length}. No resource has the key of a request: Spring writes the arguments before the method runs.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class SessionJwtTraceLogIntegrationTest {

	private static final String SPRING_WEB = "org.springframework.web";

	/** The logger of the arguments. The configuration of core keeps it at INFO, also when its parent is at TRACE. */
	private static final String ARGUMENTS = HandlerMethod.class.getName();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SessionJwtTraceLogIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private LogLevel configuredLevel;

	@BeforeEach
	void logTheArguments() {
		LoggerConfiguration configuration = logging.getLoggerConfiguration(ARGUMENTS);
		configuredLevel = configuration == null ? null : configuration.getConfiguredLevel();
		logging.setLogLevel(SPRING_WEB, LogLevel.TRACE);
		logging.setLogLevel(ARGUMENTS, LogLevel.TRACE);
	}

	/** The log level belongs to the JVM, so it must not stay for the next test class. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(SPRING_WEB, null);
		logging.setLogLevel(ARGUMENTS, configuredLevel);
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("requestsWithHeaders")
	void theLogHasNoSessionJwtWhenAnEndpointReadsAHeaderAtTheLevelTrace(HttpMethod method, String path,
			String mediaType, String body, CapturedOutput output) {
		String sessionJwt = LoginRequests.logInANewUser(mvc, tenantRunner, documents).sessionJwt();

		mvc.method(method).uri(path)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.IF_MATCH, "\"7\"")
			.header(HttpHeaders.CONTENT_TYPE, mediaType)
			.content(body)
			.exchange();

		assertThat(output.getAll().lines()).as("the log line with the arguments")
			.anyMatch(line -> line.contains("Arguments: [") && line.contains(mediaType));
		assertThat(output.getAll()).as("the log").doesNotContain(sessionJwt);
	}

	static Stream<Arguments> requestsWithHeaders() {
		String json = "application/json";
		String mergePatch = "application/merge-patch+json";
		return Stream.of(arguments(HttpMethod.POST, "/api/invokers/check", "application/xml", "<invoker/>"),
				arguments(HttpMethod.PUT, "/api/invokers/no-key", json, "{}"),
				arguments(HttpMethod.PUT, "/api/invokers/no-key/operations/getTicket", json, "{}"),
				arguments(HttpMethod.PATCH, "/api/invokers/no-key", mergePatch, "{}"),
				arguments(HttpMethod.PATCH, "/api/connectors/no-key", mergePatch, "{}"),
				arguments(HttpMethod.PATCH, "/api/connectors/no-key/values", mergePatch, "{}"),
				arguments(HttpMethod.POST, "/api/workflows", json, "{}"));
	}

}
