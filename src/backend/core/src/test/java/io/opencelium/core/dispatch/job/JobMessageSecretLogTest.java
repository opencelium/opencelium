package io.opencelium.core.dispatch.job;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.json.JSONException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OpenedSecrets;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An operator can set the root logger to TRACE. A run then uses each kind of secret of a connector: a value of the secret
 * storage, a value that core keeps as a text from before the invoker protected its item, and a proxy password. For a raw
 * request node, it uses a secret global variable, a global variable that is not secret, and the password of the global
 * proxy. No log line and no response of the start and of the read of the run record holds one of these values, also when
 * the run fails because of a damaged secret. The transport gets no usable bytes, so the run waits and sends nothing. The
 * tests set only the root logger, so each logger with a level in the configuration of core keeps it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class JobMessageSecretLogTest {

	private static final String INVOKER_FILE = "status-desk.xml";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, JobMessageSecretLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	RecordedJobMessages jobMessages;

	@Autowired
	EngineKeys engineKeys;

	@Autowired
	SecretProvider secrets;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private final LogLevel configuredLevel = logging.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)
		.getEffectiveLevel();

	@BeforeEach
	void resetTheTransport() {
		jobMessages.reset();
		jobMessages.changeEach(_ -> new byte[0]);
	}

	/** The log level belongs to the JVM, so it must not stay for the next test class. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, configuredLevel);
	}

	@Test
	void startAndReadShowNoSecretWhenTheRootLoggerIsAtTrace(CapturedOutput output) throws JSONException {
		String apiKey = "Key-" + UUID.randomUUID();
		String keptAsText = "Team-" + UUID.randomUUID();
		String proxyPassword = "Pw-" + UUID.randomUUID();
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String connector = makeAConnector(owner, apiKey, keptAsText, proxyPassword);
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("getStatus_1", """
						{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET",
						  "url": "{url}/status" }
						""".formatted(connector)).toString()));
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE);

		MvcTestResult waiting = RunRequests.start(mvc, owner.sessionJwt(), workflow);
		MvcTestResult readOfTheWaiting = RunRequests.read(mvc, owner.sessionJwt(), RunRequests.runOf(waiting));
		OpenedJobMessage opened = new JobMessageOpen(engineKeys).open(jobMessages.single()).orElseThrow();
		StoredConnectors.damageSecret(mongo, StoredConnectors.proxySecretIdOf(mongo, connector));
		MvcTestResult failed = RunRequests.start(mvc, owner.sessionJwt(), workflow);
		RunRequests.awaitTheEnd(mvc, RunRequests.runOf(failed));
		MvcTestResult readOfTheFailed = RunRequests.read(mvc, owner.sessionJwt(), RunRequests.runOf(failed));

		assertShowNone(List.of(apiKey, keptAsText, proxyPassword), output,
				List.of(waiting, readOfTheWaiting, failed, readOfTheFailed));
		RunAssertions.assertWaiting(waiting);
		assertThat(OpenedSecrets.ofItems(opened, connector)).as("the secrets that the first run used")
			.isEqualTo(Map.of("apiKey", apiKey, "team", keptAsText));
		assertThat(OpenedSecrets.proxyPasswordOf(opened, connector)).as("the proxy password that the first run used")
			.isEqualTo(proxyPassword);
		RunAssertions.assertFailed(WorkflowRequests.fieldsOf(readOfTheFailed), """
				[ { "code": "data-not-readable" } ]
				""");
		assertThat(output.getAll().lines()).as("the warnings with the connector of the damaged secret, for the operator")
			.filteredOn(line -> line.contains(" WARN ") && line.contains(RunRequests.runOf(failed)))
			.singleElement()
			.asString()
			.contains(connector);
	}

	@Test
	void startAndReadShowNoValueOfAGlobalVariableWhenTheRootLoggerIsAtTrace(CapturedOutput output)
			throws JSONException {
		String token = "Token-" + UUID.randomUUID();
		String team = "Team-" + UUID.randomUUID();
		String proxyPassword = "Pw-" + UUID.randomUUID();
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String tokenName = GlobalVariableRequests.aName();
		String teamName = GlobalVariableRequests.aName();
		String variable = makeAVariable(owner,
				GlobalVariableRequests.secretBody(tokenName, token, "https://chat.example.com"));
		makeAVariable(owner, GlobalVariableRequests.body(teamName, "\"" + team + "\""));
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "http://proxy.acme.com:3128", "username": "oc-proxy", "password": "%s" } ]
				""".formatted(proxyPassword));
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("request_1", """
						{ "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
						  "request": { "header": { "Authorization": "Bearer {#global.%s}" }, "body": "{#global.%s}" } }
						""".formatted(tokenName, teamName)).toString()));
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE);

		MvcTestResult waiting = RunRequests.start(mvc, owner.sessionJwt(), workflow);
		MvcTestResult readOfTheWaiting = RunRequests.read(mvc, owner.sessionJwt(), RunRequests.runOf(waiting));
		OpenedJobMessage opened = new JobMessageOpen(engineKeys).open(jobMessages.single()).orElseThrow();
		StoredConnectors.damageSecret(mongo,
				new StoredGlobalVariables(mongo, tenantRunner, secrets).secretIdOf(variable));
		MvcTestResult failed = RunRequests.start(mvc, owner.sessionJwt(), workflow);
		RunRequests.awaitTheEnd(mvc, RunRequests.runOf(failed));
		MvcTestResult readOfTheFailed = RunRequests.read(mvc, owner.sessionJwt(), RunRequests.runOf(failed));

		assertShowNone(List.of(token, team, proxyPassword), output,
				List.of(waiting, readOfTheWaiting, failed, readOfTheFailed));
		RunAssertions.assertWaiting(waiting);
		assertThat(OpenedSecrets.ofGlobalVariable(opened, tokenName)).as("the secret that the first run used")
			.isEqualTo(token);
		assertThat(opened.message().globalVariables().get(teamName).value()).as("the value that the first run used")
			.isEqualTo(team);
		assertThat(OpenedSecrets.ofTheGlobalProxy(opened)).as("the proxy password that the first run used")
			.isEqualTo(proxyPassword);
		RunAssertions.assertFailed(WorkflowRequests.fieldsOf(readOfTheFailed), """
				[ { "code": "data-not-readable" } ]
				""");
		assertThat(output.getAll().lines()).as("the warnings with the name of the damaged secret, for the operator")
			.filteredOn(line -> line.contains(" WARN ") && line.contains(RunRequests.runOf(failed)))
			.singleElement()
			.asString()
			.contains(tokenName);
	}

	/** Neither a response nor a log line has 1 of the values. The log must have lines at the level TRACE. */
	private static void assertShowNone(List<String> values, CapturedOutput output, List<MvcTestResult> responses) {
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE "));
		for (String value : values) {
			for (MvcTestResult response : responses) {
				assertThat(LoginRequests.bodyOf(response)).as("the response").doesNotContain(value);
			}
			assertThat(output.getAll()).as("the log").doesNotContain(value)
				.doesNotContainIgnoringCase(Bytes.asHexadecimalNumbers(value))
				.doesNotContain(Bytes.asDecimalNumbers(value));
		}
	}

	private String makeAVariable(LoggedInUser owner, ObjectNode body) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	/** The invoker protects the item {@code team} after the make of the connector, so core keeps its value as a text. */
	private String makeAConnector(LoggedInUser owner, String apiKey, String team, String proxyPassword) {
		String invoker = InvokerChanges.upload(mvc, owner, INVOKER_FILE, statusDesk("public"));
		ObjectNode body = ConnectorRequests.body("Desk", invoker,
				Map.of("url", "https://status.example.org", "apiKey", apiKey, "team", team));
		body.set("proxy", ConnectorRequests.proxy("own", "http://proxy.acme.com:3128", "oc-proxy", proxyPassword));
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile(INVOKER_FILE, statusDesk("protected")))))
			.as("the changed invoker").hasSize(1);
		return connector;
	}

	/** The invoker {@code Status Desk} with 1 more item, {@code team}. */
	private static String statusDesk(String accessOfTeam) {
		return InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"" + accessOfTeam + "\"/>");
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
