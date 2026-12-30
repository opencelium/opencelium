package io.opencelium.core.trigger.webhook;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.MongoRelay;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;

/// The requests go through the web server, because it can also write the body of a request to the log. An assertion about
/// the signature key shows no value.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
@Import(StepBeforeTheBody.class)
class WebhookSignedLogIntegrationTest {

	private static final String SIGNATURE_KEY = "<signature-key>";

	private static final MongoRelay RELAY = new MongoRelay();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add(OpenCeliumProperties.DATA_DIR, () -> dataDir.toString());
		registry.add(BootstrapProperties.MONGODB_URI,
				() -> LocalMongo.uriThrough(RELAY.port(), WebhookSignedLogIntegrationTest.class));
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	StepBeforeTheBody body;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private LogLevel levelBefore;

	private String sessionJwt;

	private String workflow;

	@BeforeEach
	void makeAWorkflowAndSetTheParentOfEachLoggerToTrace() {
		sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String draft = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID()).toString();
		workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt, draft));
		levelBefore = logging.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME).getEffectiveLevel();
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE);
	}

	/// The log level belongs to the JVM, so it must not stay for the next test class.
	@AfterEach
	void logAsBeforeAndEndTheLossOfTheDatabase() {
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, levelBefore);
		RELAY.restore();
		body.clear();
	}

	@ParameterizedTest(name = "the body of the make has the signature key: {0}")
	@ValueSource(booleans = { true, false })
	void theLogAndTheLaterResponsesHaveNoSignatureKeyWhenEachLoggerWithoutALevelIsAtTrace(boolean typed,
			CapturedOutput output) throws Exception {
		String typedKey = SignedWebhookRequests.aSignatureKey(40);

		String make = send("POST", WebhookRequests.PATH,
				typed ? SignedWebhookRequests.makeBody(workflow, GITHUB_SIGNATURE, typedKey)
						: SignedWebhookRequests.makeBody(workflow, GITHUB_SIGNATURE));

		assertThat(WebhookCalls.statusCodeOf(make)).as("the status code of the make").isEqualTo(201);
		String signatureKey = typed ? typedKey : JsonPath.read(jsonOf(make), "$.signatureKey");
		String path = WebhookRequests.PATH + "/" + JsonPath.read(jsonOf(make), "$.key");
		List<String> later = List.of(send("GET", path, ""), send("GET", WebhookRequests.PATH, ""),
				send("PATCH", path, "{\"name\": \"Shop\"}"), send("POST", path + "/call", "{\"ticket\": 4711}"),
				send("DELETE", path, ""));
		assertThat(later.stream().map(WebhookCalls::statusCodeOf)).as("the status codes of the later requests")
			.containsExactly(200, 200, 200, 404, 204);
		assertNoSignatureKey(signatureKey, String.join("", later) + (typed ? make : ""), output);
	}

	@ParameterizedTest(name = "{0}, {1} characters")
	@CsvSource({ "signed, 257", "link-only, 40" })
	void theLogAndTheResponseHaveNoSignatureKeyWhenTheMakeIsRefused(String callForm, int characters,
			CapturedOutput output) throws Exception {
		String signatureKey = SignedWebhookRequests.aSignatureKey(characters);

		String make = send("POST", WebhookRequests.PATH,
				SignedWebhookRequests.makeBodyWith(workflow, "\"callForm\": \"" + callForm + "\", \"signature\": "
						+ GITHUB_SIGNATURE + ", \"signatureKey\": \"" + signatureKey + "\""));

		assertThat(WebhookCalls.statusCodeOf(make)).as("the status code of the make").isEqualTo(400);
		assertThat(JsonPath.<List<String>>read(jsonOf(make), "$.errors[*].field")).as("errors")
			.containsExactly("signatureKey");
		assertNoSignatureKey(signatureKey, make, output);
	}

	/// The database is lost after the check of the session JWT, so core has the signature key when the make fails.
	@Test
	void theLogAndTheResponseHaveNoSignatureKeyWhenTheDatabaseIsLostDuringTheMake(CapturedOutput output)
			throws Exception {
		String signatureKey = SignedWebhookRequests.aSignatureKey(40);
		String make = SignedWebhookRequests.makeBody(workflow, GITHUB_SIGNATURE, signatureKey);
		assertThat(WebhookCalls.statusCodeOf(send("POST", WebhookRequests.PATH, make)))
			.as("the status code of the same make before the loss").isEqualTo(201);
		body.set(RELAY::cut);

		String response = send("POST", WebhookRequests.PATH, make);
		RELAY.restore();

		assertThat(body.isWaiting()).as("the loss did not come").isFalse();
		assertThat(WebhookCalls.statusCodeOf(response)).as("the status code of the make").isBetween(500, 599);
		assertNoSignatureKey(signatureKey, response, output);
	}

	/// A failure shows each log line with the signature key, so that its logger is known, but not the signature key.
	private static void assertNoSignatureKey(String signatureKey, String responses, CapturedOutput output) {
		List<String> lines = output.getAll()
			.lines()
			.filter(line -> line.contains(signatureKey))
			.map(line -> line.replace(signatureKey, SIGNATURE_KEY))
			.toList();
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE "));
		assertThat(lines).as("the log lines with the signature key").isEmpty();
		assertThat(responses.contains(signatureKey)).as("the signature key in a response").isFalse();
	}

	private static String jsonOf(String response) {
		return response.substring(response.indexOf('{'), response.lastIndexOf('}') + 1);
	}

	private String send(String method, String path, String json) throws IOException {
		return new WebhookCalls(port).sendText(method + " " + path + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
				+ "Authorization: Bearer " + sessionJwt + "\r\nContent-Type: application/json\r\nContent-Length: "
				+ json.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + json);
	}

}
