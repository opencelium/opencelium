package io.opencelium.core.trigger.call;

import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.MongoRelay;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// With `server.forward-headers-strategy: native`, Tomcat has 1 more valve, which can write the path of each request to
/// the log. The configuration for an installation behind a proxy recommends this value.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
class WebhookCallLogTest {

	private static final String CALL_PATH = "<call-path>";

	private static final String ACCESS_KEY = "<access-key>";

	private static final Duration TIMEOUT = Duration.ofSeconds(60);

	private static final MongoRelay RELAY = new MongoRelay();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add(OpenCeliumProperties.DATA_DIR, () -> dataDir.toString());
		registry.add(BootstrapProperties.MONGODB_URI, () -> LocalMongo.uriThrough(RELAY.port(), WebhookCallLogTest.class));
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
		registry.add("server.forward-headers-strategy", () -> "native");
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private LogLevel levelBefore;

	private Webhook webhook;

	@BeforeEach
	void makeAWebhookAndSetTheParentOfEachLoggerToTrace() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String body = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID()).toString();
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt, body));
		webhook = WebhookCalls.make(mvc, sessionJwt, workflow, "link-only");
		levelBefore = logging.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME).getEffectiveLevel();
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE);
	}

	/// The log level belongs to the JVM, so it must not stay for the next test class.
	@AfterEach
	void logAsBeforeAndEndTheLossOfTheDatabase() {
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, levelBefore);
		RELAY.restore();
	}

	/// The HTTP client of the JDK refuses to send some of these requests, so the test writes them to a socket.
	@ParameterizedTest(name = "{0}")
	@MethodSource("callsWithTheAccessKey")
	void theLogTheRunRecordsAndTheResponseHaveNoAccessKeyWhenEachLoggerWithoutALevelIsAtTrace(String name,
			String request, List<Integer> statusCodes, CapturedOutput output) throws Exception {
		assertACorrectCallStartsARun();

		String response = send(request);

		assertThat(statusCodeOf(response)).as("the status code").isIn(statusCodes);
		assertNoAccessKey(response, output);
	}

	/// Core can refuse a call with a character that is not allowed before or after the look at the access key. A method
	/// that is not one of HTTP gets 400 from the firewall of Spring Security: a 405 shows that somebody opened it.
	static Stream<Arguments> callsWithTheAccessKey() {
		String version = " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n";
		String withTheHeader = "POST <call-path>" + version + "Content-Length: 0\r\nX-Webhook-Access-Key: <access-key>";
		String end = "\r\n\r\n";
		return Stream.of(arguments("a correct call with the header", withTheHeader + end, List.of(200)),
				arguments("a correct call with the link", "GET <call-path>/<access-key>" + version + "\r\n", List.of(200)),
				arguments("a character too much in the header", withTheHeader + "x" + end, List.of(404)),
				arguments("a character too much in the link", "GET <call-path>/<access-key>x" + version + "\r\n",
						List.of(404)),
				arguments("another method", "PUT <call-path>/<access-key>" + version + "Content-Length: 0" + end,
						List.of(405)),
				arguments("a method that is not a method of HTTP",
						"SYNC <call-path>/<access-key>" + version + "Content-Length: 0" + end, List.of(400)),
				arguments("a multipart body",
						"POST <call-path>/<access-key>" + version
								+ "Content-Type: multipart/form-data; boundary=oc\r\nContent-Length: 6\r\n\r\n--oc--",
						List.of(415)),
				arguments("a slash after the access key", "GET <call-path>/<access-key>/" + version + "\r\n", List.of(401)),
				arguments("a multipart body and a slash after the access key",
						"POST <call-path>/<access-key>/" + version
								+ "Content-Type: multipart/form-data; boundary=oc\r\nContent-Length: 6\r\n\r\n--oc--",
						List.of(415)),
				arguments("a character that the query must escape",
						"GET <call-path>/<access-key>?name={" + version + "\r\n", List.of(400)),
				arguments("a semicolon after the access key", "GET <call-path>/<access-key>;v=1" + version + "\r\n",
						List.of(400, 404)),
				arguments("a control character in the header", withTheHeader + "\u0001" + end, List.of(400)),
				arguments("a character in the header that is not ASCII", withTheHeader + "\u200B" + end,
						List.of(400, 404)));
	}

	@Test
	void theLogAndTheResponseHaveNoAccessKeyWhenTheDatabaseIsLost(CapturedOutput output) throws Exception {
		assertACorrectCallStartsARun();
		RELAY.cut();

		String withTheLink = send("GET <call-path>/<access-key> HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
		String withTheHeader = send("POST <call-path> HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
				+ "Content-Length: 0\r\nX-Webhook-Access-Key: <access-key>\r\n\r\n");
		RELAY.restore();

		assertThat(statusCodeOf(withTheLink)).as("the status code with the link").isBetween(500, 599);
		assertThat(statusCodeOf(withTheHeader)).as("the status code with the header").isBetween(500, 599);
		assertNoAccessKey(withTheLink + withTheHeader, output);
	}

	/// So the access key of the test is one that a finder can use.
	private void assertACorrectCallStartsARun() throws Exception {
		RunRequests.awaitTheEnd(mvc, WebhookCalls.runOf(new WebhookCalls(port).withTheHeader(webhook)));
	}

	/// A failure shows each log line with the access key, so that its logger is known, but not the access key.
	private void assertNoAccessKey(String response, CapturedOutput output) {
		List<String> lines = output.getAll()
			.lines()
			.filter(line -> line.contains(webhook.accessKey()))
			.map(line -> line.replace(webhook.accessKey(), ACCESS_KEY))
			.toList();
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE").anyMatch(line -> line.contains(" TRACE "));
		assertThat(lines).as("the log lines with the access key").isEmpty();
		assertThat(response.replace(webhook.accessKey(), ACCESS_KEY)).as("the response").doesNotContain(ACCESS_KEY);
		boolean isInARunRecord = mongo.getCollection(StoredRuns.COLLECTION)
			.find()
			.into(new ArrayList<>())
			.stream()
			.anyMatch(run -> run.toJson().contains(webhook.accessKey()));
		assertThat(isInARunRecord).as("the access key in a run record").isFalse();
	}

	private static int statusCodeOf(String response) {
		assertThat(response).as("the response").startsWith("HTTP/1.1 ");
		return Integer.parseInt(response.substring(9, 12));
	}

	private String send(String request) throws Exception {
		try (Socket connection = new Socket(HttpCalls.SERVER_ADDRESS, port)) {
			connection.setSoTimeout((int) TIMEOUT.toMillis());
			connection.getOutputStream()
				.write(request.replace(CALL_PATH, webhook.callPath())
					.replace(ACCESS_KEY, webhook.accessKey())
					.getBytes(StandardCharsets.UTF_8));
			return new String(connection.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

}
