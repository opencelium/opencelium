package io.opencelium.worker;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.assertj.core.api.Assertions.assertThat;

/// The worker has no endpoint, but a proxy with an incorrect address can send it a request of core with a credential.
/// Its own property gives this class its own Tomcat: one that already refused a request writes the next one at DEBUG.
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
@ExtendWith(OutputCaptureExtension.class)
class TomcatRequestLogTest {

	private static final String SUPPRESSION_TIME = "org.apache.juli.logging.UserDataHelper.SUPPRESSION_TIME";

	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	@LocalServerPort
	int port;

	/// Tomcat writes only the first request that it refuses at INFO, and the next ones of 24 hours at DEBUG. With 0 it
	/// writes each one at INFO, so no case depends on the order of the cases.
	@BeforeAll
	static void writeEachRefusedRequestAtInfo() {
		System.setProperty(SUPPRESSION_TIME, "0");
	}

	@AfterAll
	static void writeRefusedRequestsAsBefore() {
		System.clearProperty(SUPPRESSION_TIME);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(quoteCharacter = '`', textBlock = """
			a character that a link must escape,       /no-endpoint?code=VALUE{, Accept: */*,                        400
			a control character in a header,           /no-endpoint,             Authorization: Bearer VALUE\u0001x, 400
			a space before the colon of a header,      /no-endpoint,             Authorization : Bearer VALUE,       400
			a cookie with a character that is refused, /no-endpoint,             Cookie: other=VALUE"x,              404
			""")
	void theLogAndTheResponseHaveNoValueOfABrokenRequest(String name, String target, String header, int status,
			CapturedOutput output) throws IOException {
		String value = "Value-" + UUID.randomUUID();
		String request = "GET " + target + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + header + "\r\n\r\n";

		String response = send(request.replace("VALUE", value));

		assertThat(response).as("the response").startsWith("HTTP/1.1 " + status).doesNotContain(value);
		assertThat(output.getAll()).as("the log").doesNotContain(value);
	}

	private String send(String request) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(Math.toIntExact(TIMEOUT.toMillis()));
			socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
			return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

}
