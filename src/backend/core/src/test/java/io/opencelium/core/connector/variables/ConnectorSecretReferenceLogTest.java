package io.opencelium.core.connector.variables;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests.SecretVariable;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/// An operator can set the parent loggers to TRACE to search for a fault.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorSecretReferenceLogTest {

	private static final List<String> PARENT_LOGGERS = List.of("io.opencelium", "org.springframework", "org.apache",
			"com.jayway");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSecretReferenceLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private final String secret = "Secret-" + UUID.randomUUID();

	private LoggedInUser owner;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void anOwnerAndAnExternalSystemWithoutAStub() {
		external.server().resetAll();
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/// The log level belongs to the JVM, so it must not stay for the next test class.
	@AfterEach
	void logAsBefore() {
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, null));
	}

	@Test
	void noResponseRunRecordOrLogLineHoldsTheSecretWhenTheExternalSystemAcceptsIt(CapturedOutput output) {
		external.server().stubFor(get(anyUrl()).willReturn(okJson("{ \"version\": \"4.2\" }")));

		List<String> bodies = useTheConnector("ok", "completed");

		assertNoSecretIn(bodies, output);
	}

	@Test
	void noResponseRunRecordOrLogLineHoldsTheSecretWhenTheExternalSystemRefusesAndRepeatsIt(CapturedOutput output) {
		external.server().stubFor(get(anyUrl()).willReturn(aResponse().withStatus(403)
			.withHeader("X-Refused", secret)
			.withBody("{ \"error\": \"No access with %s\" }".formatted(secret))));

		List<String> bodies = useTheConnector("auth-failed", "failed");

		assertNoSecretIn(bodies, output);
	}

	/// The loggers go to TRACE after the make of the global variable, whose body has the secret.
	private List<String> useTheConnector(String testStatus, String runState) {
		SecretVariable variable = GlobalVariableRequests.makeASecret(mvc, owner, secret, external.url());
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"public\"/>"));
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, LogLevel.TRACE));

		List<MvcTestResult> responses = new ArrayList<>();
		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk", invoker, Map.of("url", external.url(), "apiKey", variable.reference()))
			.toString());
		String connector = ConnectorRequests.keyOf(make);
		responses.add(make);
		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner, connector,
				"{ \"acceptAddresses\": true, \"values\": { \"team\": \"red\" } }");
		assertThat(change).as("the change of the connector").hasStatusOk();
		responses.add(change);
		MvcTestResult test = ConnectorRequests.test(mvc, owner.sessionJwt(), connector);
		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo(testStatus);
		responses.add(test);
		responses.add(ConnectorRequests.read(mvc, owner.sessionJwt(), connector));
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("getStatus_1", """
						{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET",
						  "url": "{url}/status", "request": { "header": { "X-Api-Key": "{apiKey}" } } }
						""".formatted(connector)).toString()));
		String run = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", runState);
		responses.add(RunRequests.read(mvc, owner.sessionJwt(), run));
		external.server().verify(2,
				getRequestedFor(urlEqualTo("/status")).withHeader("X-Api-Key", equalTo(secret)));
		return responses.stream().map(LoginRequests::bodyOf).toList();
	}

	/// The first check shows that the loggers write their lines at the level TRACE. A log line can also show the bytes of
	/// a text as numbers.
	private void assertNoSecretIn(List<String> bodies, CapturedOutput output) {
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE "));
		assertThat(bodies).as("the responses").allSatisfy(body -> assertThat(body).doesNotContain(secret));
		assertThat(output.getAll()).as("the application log").doesNotContain(secret)
			.doesNotContainIgnoringCase(Bytes.asHexadecimalNumbers(secret))
			.doesNotContain(Bytes.asDecimalNumbers(secret));
	}

}
