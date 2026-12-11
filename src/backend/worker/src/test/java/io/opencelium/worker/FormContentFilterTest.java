package io.opencelium.worker;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * The worker reads no body of the type {@code application/x-www-form-urlencoded} before it answers a request. The
 * request announces a large body and sends only a small part of it. When a filter reads the body, the request waits
 * for the rest and gets no response; without such a filter, the worker answers 404 at once, because it has no
 * endpoint at the path.
 * <p>
 * The test turns on the Spring Boot property of the form content filter, so it also proves that a configuration
 * cannot turn that filter on again.
 * <p>
 * The test runs the application on a random port with Tomcat and writes the request through a socket, so that the
 * body can stay incomplete.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = "spring.mvc.formcontent.filter.enabled=true")
class FormContentFilterTest {

	/** The length that the request announces: far more than the part that the test sends. */
	private static final int ANNOUNCED_LENGTH = 64 * 1_048_576;

	private static final int SENT_VALUE_LENGTH = 1024;

	/** The time limit of the response: a request that waits for the rest of its body fails the test. */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	@LocalServerPort
	int port;

	@Test
	void putGets404WhenTheFormBodyIsIncomplete() throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(Math.toIntExact(TIMEOUT.toMillis()));
			OutputStream out = socket.getOutputStream();
			out.write(("PUT /no-endpoint HTTP/1.1\r\nHost: localhost\r\n"
					+ "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: %d\r\n\r\n")
				.formatted(ANNOUNCED_LENGTH)
				.getBytes(StandardCharsets.US_ASCII));
			out.write(("a=" + "x".repeat(SENT_VALUE_LENGTH)).getBytes(StandardCharsets.US_ASCII));
			out.flush();

			assertThat(statusLine(socket.getInputStream())).as("the status line of the response")
				.startsWith("HTTP/1.1 404");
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
			fail("no response within %s: the worker waits for the rest of the form body", TIMEOUT);
		}
		return line.toString();
	}

}
