package io.opencelium.core.config.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Core reads no body of a PUT, PATCH or DELETE request of the type {@code application/x-www-form-urlencoded} before
 * the Spring Security filter chain refuses a request without a token. The request announces a large body and sends
 * only a small part of it. When a filter before the chain reads the body, the request waits for the rest and gets no
 * response; without such a filter, the chain answers 401 at once.
 * <p>
 * The test turns on the Spring Boot property of the form content filter, so it also proves that a configuration
 * cannot turn that filter on again.
 * <p>
 * The test runs the application on a random port with Tomcat and writes the request through a socket, so that the
 * body can stay incomplete.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class FormContentFilterIntegrationTest {

	/** The length that the request announces: far more than the part that the test sends. */
	private static final int ANNOUNCED_LENGTH = 64 * 1_048_576;

	private static final int SENT_VALUE_LENGTH = 1024;

	/** The time limit of the response: a request that waits for the rest of its body fails the test. */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, FormContentFilterIntegrationTest.class, () -> dataDir);
		registry.add("spring.mvc.formcontent.filter.enabled", () -> "true");
	}

	@LocalServerPort
	int port;

	@ParameterizedTest
	@CsvSource({ "PUT, /api/invokers/x", "DELETE, /api/invokers/x", "PATCH, /api/settings" })
	void requestGets401WhenTheFormBodyIsIncompleteAndTheTokenIsMissing(String method, String path)
			throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(Math.toIntExact(TIMEOUT.toMillis()));
			OutputStream out = socket.getOutputStream();
			out.write(("%s %s HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/x-www-form-urlencoded\r\n"
					+ "Content-Length: %d\r\n\r\n").formatted(method, path, ANNOUNCED_LENGTH)
				.getBytes(StandardCharsets.US_ASCII));
			out.write(("a=" + "x".repeat(SENT_VALUE_LENGTH)).getBytes(StandardCharsets.US_ASCII));
			out.flush();

			assertThat(statusLine(socket.getInputStream())).as("the status line of the response")
				.startsWith("HTTP/1.1 401");
		}
	}

	private static String statusLine(InputStream in) throws IOException {
		StringBuilder line = new StringBuilder();
		try {
			for (int next = in.read(); next != -1 && next != '\r'; next = in.read()) {
				line.append((char) next);
			}
		}
		catch (SocketTimeoutException e) {
			fail("no response within %s: core waits for the rest of the form body", TIMEOUT);
		}
		return line.toString();
	}

}
