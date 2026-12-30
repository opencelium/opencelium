package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * No response and no application log line holds a credential or the value of a global variable that a run uses, also when an
 * operator sets the parent loggers to TRACE to search for a fault. A run with 2 nodes uses each kind of them:
 * <ul>
 * <li>The {@code request} node {@code notify_1} sends a secret global variable in a header and a global variable that is not
 * secret in the body, through the global proxy, which needs a password.</li>
 * <li>The {@code operation} node {@code getStatus_1} sends a protected value of its connector in an authentication step, and
 * then the token of the response. The own proxy of the connector needs another password.</li>
 * </ul>
 * This is true when each node is done, and when the external system refuses the login or the request and repeats these
 * values in its answer. Each test first shows that the external system and the proxies got the values.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunSecretLogTest {

	/** The parents of the loggers of the application, of Spring, of Apache HttpClient and of Jayway JsonPath. */
	private static final List<String> PARENT_LOGGERS = List.of("io.opencelium", "org.springframework", "org.apache",
			"com.jayway");

	private static final String LOGIN = "/oauth/token";

	private static final String STATUS = "/status";

	private static final String MESSAGES = "/messages";

	private static final String OWN_USERNAME = "own-proxy";

	private static final String GLOBAL_USERNAME = "oc-proxy";

	private static FakeExternalSystem external;

	private static TestProxy globalProxy;

	private static TestProxy ownProxy;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSecretLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private final String globalSecret = "Variable-" + UUID.randomUUID();

	/** The value of the global variable that is not secret. */
	private final String team = "Support-" + UUID.randomUUID();

	private final String clientSecret = "Secret-" + UUID.randomUUID();

	private final String token = "Token-" + UUID.randomUUID();

	private final String ownPassword = "Pw-" + UUID.randomUUID();

	private final String globalPassword = "Pw-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystemAndTheProxies() {
		external = new FakeExternalSystem();
		globalProxy = new TestProxy();
		ownProxy = new TestProxy();
	}

	@AfterAll
	static void stopTheExternalSystemAndTheProxies() {
		ownProxy.close();
		globalProxy.close();
		external.close();
	}

	@BeforeEach
	void resetTheFakes() {
		globalProxy.reset();
		globalProxy.requireCredentials(GLOBAL_USERNAME, globalPassword);
		ownProxy.reset();
		ownProxy.requireCredentials(OWN_USERNAME, ownPassword);
		external.server().resetAll();
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		external.server().stubFor(post(urlPathEqualTo(LOGIN))
			.willReturn(okJson("{ \"access_token\": \"%s\" }".formatted(token))));
		external.server().stubFor(get(urlPathEqualTo(STATUS)).willReturn(okJson("{ \"version\": \"4.2\" }")));
	}

	/** The log level belongs to the JVM, so it must not stay for the next test class. */
	@AfterEach
	void logAsBefore() {
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, null));
	}

	@Test
	void theResponsesAndTheLogHoldNoCredentialAndNoGlobalVariableWhenEachNodeIsDone(CapturedOutput output) {
		List<MvcTestResult> responses = runTheWorkflow("completed");

		assertTheValuesWentOut();
		external.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS))
			.withHeader("Authorization", equalTo("Bearer " + token)));
		assertNoValueIn(responses, output);
	}

	/** The first request to each path fails, so the engine puts each value into its request 2 times. */
	@Test
	void theResponsesAndTheLogHoldNoCredentialAndNoGlobalVariableWhenEachNodeRepeatsItsRequest(CapturedOutput output) {
		String values = String.join(" ", globalSecret, team, clientSecret, token);
		for (String path : List.of(MESSAGES, LOGIN, STATUS)) {
			external.server().stubFor(any(urlPathEqualTo(path)).inScenario(path)
				.whenScenarioStateIs(Scenario.STARTED)
				.willSetStateTo("free")
				.willReturn(aResponse().withStatus(503)
					.withHeader("X-Busy", values)
					.withBody("{ \"error\": \"Busy with %s\" }".formatted(values))));
		}

		List<MvcTestResult> responses = runTheWorkflow("completed",
				"\"retry\": { \"maxAttempts\": 3, \"delaySeconds\": 1 },");

		assertTheValuesWentOut(2);
		external.server().verify(2, getRequestedFor(urlPathEqualTo(STATUS))
			.withHeader("Authorization", equalTo("Bearer " + token)));
		assertNoValueIn(responses, output);
	}

	/** @param refused the path of the request that gets the status code 403 with the values in a header and in the body */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { LOGIN, STATUS })
	void theResponsesAndTheLogHoldNoCredentialAndNoGlobalVariableWhenTheExternalSystemRefusesARequestAndRepeatsThem(
			String refused, CapturedOutput output) {
		String values = String.join(" ", globalSecret, team, clientSecret, token);
		external.server().stubFor(any(urlPathEqualTo(refused)).willReturn(aResponse().withStatus(403)
			.withHeader("X-Refused", values)
			.withBody("{ \"error\": \"No access with %s\" }".formatted(values))));

		List<MvcTestResult> responses = runTheWorkflow("failed");

		assertTheValuesWentOut();
		assertNoValueIn(responses, output);
	}

	/**
	 * Runs the 2 nodes. The loggers go to TRACE after the make of the workflow, so the log has only the lines of the run and
	 * of its reads at this level.
	 *
	 * @param state the end state that the run must have
	 * @return the response to the start, and the one of a read after the end of the run
	 */
	private List<MvcTestResult> runTheWorkflow(String state) {
		return runTheWorkflow(state, "");
	}

	/** The fields go into each node, as JSON with a comma at the end. */
	private List<MvcTestResult> runTheWorkflow(String state, String fields) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "%s", "username": "%s", "password": "%s" } ]
				""".formatted(globalProxy.url(), GLOBAL_USERNAME, globalPassword));
		String secretName = makeAVariable(owner,
				name -> GlobalVariableRequests.secretBody(name, globalSecret, external.url()));
		String teamName = makeAVariable(owner, name -> GlobalVariableRequests.body(name, "\"" + team + "\""));
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("notify_1", """
				{ "type": "request", %s "method": "POST", "url": "%s/messages",
				  "request": { "header": { "Authorization": "Bearer {#global.%s}" },
				               "body": { "text": "New status for {#global.%s}" } } }
				""".formatted(fields, external.url(), secretName, teamName));
		nodes.put("getStatus_1", """
				{ "type": "operation", %s "connector": "%s", "operation": "getStatus", "method": "GET",
				  "url": "{url}/status", "request": { "header": { "Authorization": "Bearer {accessToken}" } } }
				""".formatted(fields, makeAConnector(owner)));
		String workflow = WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withNodes(nodes).toString()));
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, LogLevel.TRACE));

		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), workflow);
		String run = RunRequests.runOf(start);
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", state);
		return List.of(start, RunRequests.read(mvc, owner.sessionJwt(), run));
	}

	/**
	 * Makes a global variable of the owner, which core must keep, and gives its name.
	 *
	 * @param bodyOf gives the body of the make for the name
	 */
	private String makeAVariable(LoggedInUser owner, Function<String, ObjectNode> bodyOf) {
		String name = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(
				GlobalVariableRequests.make(mvc, owner.sessionJwt(), bodyOf.apply(name).toString()));
		return name;
	}

	/** The step {@code login} of the connector sends the client secret, and its own proxy has a login. */
	private String makeAConnector(LoggedInUser owner) {
		ObjectNode body = ConnectorRequests.body("Desk",
				InvokerChanges.upload(mvc, owner, "token-desk.xml", InvokerFiles.tokenDesk("{url}" + LOGIN)),
				Map.of("url", external.url(), "clientSecret", clientSecret));
		body.set("proxy", ConnectorRequests.proxy("own", ownProxy.url(), OWN_USERNAME, ownPassword));
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	private void assertTheValuesWentOut() {
		assertTheValuesWentOut(1);
	}

	private void assertTheValuesWentOut(int times) {
		external.server().verify(times, postRequestedFor(urlPathEqualTo(MESSAGES))
			.withHeader("Authorization", equalTo("Bearer " + globalSecret))
			.withRequestBody(equalToJson("{ \"text\": \"New status for " + team + "\" }")));
		external.server().verify(times, postRequestedFor(urlPathEqualTo(LOGIN))
			.withHeader("X-Client-Secret", equalTo(clientSecret)));
		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.contains(new ProxyRequest("POST", external.url() + MESSAGES,
					TestProxy.basicAuthorization(GLOBAL_USERNAME, globalPassword)));
		assertThat(ownProxy.requests()).as("the requests to the own proxy")
			.contains(new ProxyRequest("POST", external.url() + LOGIN,
					TestProxy.basicAuthorization(OWN_USERNAME, ownPassword)));
	}

	/**
	 * The first check shows that the loggers write their lines at the level TRACE. A password for a proxy goes out in its
	 * Base64 form, and a log line can also show the bytes of a text as numbers.
	 */
	private void assertNoValueIn(List<MvcTestResult> responses, CapturedOutput output) {
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE "));
		for (String value : List.of(globalSecret, team, clientSecret, token, ownPassword, globalPassword,
				base64Of(OWN_USERNAME, ownPassword), base64Of(GLOBAL_USERNAME, globalPassword))) {
			assertThat(responses).as("the responses")
				.allSatisfy(response -> assertThat(LoginRequests.bodyOf(response)).doesNotContain(value));
			assertThat(output.getAll()).as("the application log").doesNotContain(value)
				.doesNotContainIgnoringCase(Bytes.asHexadecimalNumbers(value))
				.doesNotContain(Bytes.asDecimalNumbers(value));
		}
	}

	private static String base64Of(String username, String password) {
		return TestProxy.basicAuthorization(username, password).substring("Basic ".length());
	}

}
