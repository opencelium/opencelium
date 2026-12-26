package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A connector test sends each authentication step that the test request needs before the test request, and the test
 * request holds the values of the step items of these steps. The step references give the order, also when the invoker
 * lists a later step first, and the test sends no step that the test request does not need. When the address of a
 * needed step is not an accepted address, or a needed step has no address, the test gives the status code 409 with the
 * error code {@code new-address} or {@code no-address}, sends no request and keeps the stored result.
 * <p>
 * A failed authentication step ends the test: the test request is not sent, and the result has the field {@code step}
 * with the ID of the failed step. The status code 401 or 403 of a step, an error condition of the step, and a step
 * reference that finds no value give {@code auth-failed} with the reason {@code status-code}, {@code error-condition}
 * or {@code no-value}. Another status code, also 404, and a failure of the connection give {@code down}. A successful
 * test, and a test whose test request fails after each step succeeded, have {@code step} as {@code null}. No response
 * and no log line holds the token or the protected value.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}, which records each request in the order of arrival.
 * The invokers of the tests are {@link InvokerFiles#tokenDesk(String)}, whose test operation needs the step
 * {@code login} (<code>POST {url}/oauth/token</code>) and not the step {@code adminLogin}, and
 * {@link InvokerFiles#chainDesk()}, whose test operation needs the step {@code exchange}
 * (<code>POST {url}/oauth/token</code>), which needs the step {@code login} (<code>POST {url}/oauth/login</code>). Each
 * connector has the URL of the external system as {@code url}, so the make accepts the address of each step, and a
 * protected value of {@code clientSecret} that occurs in no other place.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorTestStepTest {

	private static final String TOKEN_FILE_NAME = "token-desk.xml";

	private static final String CHAIN_FILE_NAME = "chain-desk.xml";

	private static final String TOKEN_PATH = "/oauth/token";

	private static final String LOGIN_PATH = "/oauth/login";

	private static final String ADMIN_TOKEN_PATH = "/admin/token";

	private static final String STATUS_PATH = "/status";

	/** The URL of the step {@code login} of the invoker at the make. */
	private static final String LOGIN_URL = "{url}" + TOKEN_PATH;

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestStepTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The token of the token endpoint, new for each test. */
	private final String token = "Token-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.close();
	}

	@BeforeEach
	void resetTheExternalSystem() {
		externalSystem.server().resetAll();
	}

	@Test
	void connectorTestSendsTheStepFirstAndTheTokenInTheTestRequestWhenTheTestOperationUsesAStepItem() {
		Connector connector = aTokenDeskConnector();
		answerTheToken();
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200)
			.containsEntry("step", null);
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.startsWith("POST " + TOKEN_PATH)
			.endsWith("GET " + STATUS_PATH);
		assertThat(headerAt(TOKEN_PATH, "X-Client-Secret")).as("the header X-Client-Secret of the step")
			.isEqualTo(connector.clientSecret());
		assertThat(headerAt(STATUS_PATH, "Authorization")).as("the header Authorization of the test request")
			.isEqualTo("Bearer " + token);
	}

	/** The step {@code adminLogin} gives the step item of the operation {@code deleteTickets}, not of the test. */
	@Test
	void connectorTestSendsOnlyTheStepThatTheTestRequestNeedsWhenTheInvokerHasAnotherStep() {
		Connector connector = aTokenDeskConnector();
		answerTheToken();
		answerJson(ADMIN_TOKEN_PATH, 200, "{\"access_token\": \"Admin-" + UUID.randomUUID() + "\"}");
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH, "GET " + STATUS_PATH);
	}

	/**
	 * The invoker lists the step {@code exchange} first, but its header needs the step item of the step {@code login},
	 * so the step references give the order {@code login}, {@code exchange}, then the test request. The test request
	 * names the step item of {@code exchange} through the computed item {@code bearer}.
	 */
	@Test
	void connectorTestSendsTheStepsInTheOrderOfTheStepReferencesWhenAStepNeedsAStepItemOfAnotherStep() {
		Connector connector = aChainDeskConnector();
		String session = "Session-" + UUID.randomUUID();
		answerJson(LOGIN_PATH, 200, "{\"session\": \"" + session + "\"}");
		answerTheToken();
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test").containsEntry("status", "ok");
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + LOGIN_PATH, "POST " + TOKEN_PATH, "GET " + STATUS_PATH);
		assertThat(headerAt(TOKEN_PATH, "X-Session")).as("the header X-Session of the step exchange")
			.isEqualTo(session);
		assertThat(headerAt(STATUS_PATH, "Authorization")).as("the header Authorization of the test request")
			.isEqualTo("Bearer " + token);
	}

	/**
	 * The changed invoker sends the step {@code login} to the same server under the host name {@code localhost}, a new
	 * address. The URL of the test operation keeps its accepted address.
	 */
	@Test
	void connectorTestGivesNewAddressWithTheAddressAndSendsNoRequestWhenTheInvokerChangesTheUrlOfANeededStep() {
		Connector connector = aTestedTokenDeskConnector("Secret-" + UUID.randomUUID());
		replaceTheInvoker(connector, InvokerFiles.tokenDesk(externalSystem.localhostUrl() + TOKEN_PATH));
		Map<String, Object> before = storedResultOf(connector);

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "new-address");
		assertThat(test).bodyJson().extractingPath("$.address").as("the field address")
			.isEqualTo(externalSystem.localhostUrl());
		assertNoRequestAndKept(connector, before);
	}

	/**
	 * A protected item in the port of the step gives no address. The protected value is the port of the external
	 * system, so a request that core sends by mistake reaches the external system.
	 */
	@Test
	void connectorTestGivesNoAddressAndSendsNoRequestWhenTheInvokerChangesTheUrlOfANeededStepToAUrlWithoutAddress() {
		Connector connector = aTestedTokenDeskConnector(String.valueOf(externalSystem.server().port()));
		replaceTheInvoker(connector, InvokerFiles.tokenDesk("http://127.0.0.1:{clientSecret}" + TOKEN_PATH));
		Map<String, Object> before = storedResultOf(connector);

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "no-address");
		assertNoRequestAndKept(connector, before);
	}

	/** The read keeps the result of the test. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 401, 403 })
	void connectorTestGivesAuthFailedWithTheStatusCodeAndTheStepAndSendsNoTestRequestWhenTheStepGets401Or403(
			int statusCode) {
		Connector connector = aTokenDeskConnector();
		answerJson(TOKEN_PATH, statusCode, "{\"error\": \"invalid_client\"}");
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", statusCode)
			.containsEntry("step", "login");
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH);
		assertThat(storedResultOf(connector)).as("the result of the read")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", statusCode);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedSteps")
	void connectorTestGivesAuthFailedWithTheReasonAndTheStepAndSendsNoTestRequestWhenTheStepHasAnErrorConditionOrNoValue(
			String form, String body, String reason) {
		Connector connector = aTokenDeskConnector();
		answerJson(TOKEN_PATH, 200, body);
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", reason)
			.containsEntry("statusCode", 200)
			.containsEntry("step", "login");
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH);
	}

	static Stream<Arguments> refusedSteps() {
		return Stream.of(
				arguments("an error condition", "{\"error\": \"locked\", \"access_token\": \"T-1\"}",
						"error-condition"),
				arguments("no value", "{\"token_type\": \"Bearer\"}", "no-value"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepsOfASystemThatIsDown")
	void connectorTestGivesDownWithTheReasonAndTheStepAndSendsNoTestRequestWhenTheStepGets404Or500OrNoConnection(
			String form, ResponseDefinitionBuilder answer, String reason, Integer statusCode) {
		Connector connector = aTokenDeskConnector();
		externalSystem.server().stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(answer));
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", reason)
			.containsEntry("statusCode", statusCode)
			.containsEntry("step", "login");
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH);
	}

	static Stream<Arguments> stepsOfASystemThatIsDown() {
		return Stream.of(arguments("the status code 404", aResponse().withStatus(404), "status-code", 404),
				arguments("the status code 500", aResponse().withStatus(500), "status-code", 500),
				arguments("a failure of the connection", aResponse().withFault(Fault.EMPTY_RESPONSE), "no-connection",
						null));
	}

	/** The step item has the token of 600,000 characters 2 times, and the values of a test have 1,048,576 or less. */
	@Test
	void connectorTestGivesAuthFailedWithNoValueAndSendsNoTestRequestWhenTheStepValuesAreAboveTheLimit() {
		String file = InvokerFiles.tokenDesk(LOGIN_URL)
			.replace("{#login.body.$.access_token}", "{#login.body.$.concat($.access_token,$.access_token)}");
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, file, "Secret-" + UUID.randomUUID());
		answerJson(TOKEN_PATH, 200, "{\"access_token\": \"" + "t".repeat(600_000) + "\"}");
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "no-value")
			.containsEntry("step", "login");
		assertThat(requestsAtTheExternalSystem()).as("the requests of the test").containsExactly("POST " + TOKEN_PATH);
	}

	/** The step {@code login} succeeds, and the test request gets 401, so no authentication step failed. */
	@Test
	void connectorTestGivesAuthFailedWithoutAStepWhenTheStepSucceedsAndTheTestRequestGets401() {
		Connector connector = aTokenDeskConnector();
		answerTheToken();
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(401)));

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", 401)
			.containsEntry("step", null);
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH, "GET " + STATUS_PATH);
	}

	/** The first step of the chain succeeds, and the second step gets 401. */
	@Test
	void connectorTestGivesTheIdOfTheSecondStepAndSendsNoTestRequestWhenTheSecondStepOfAChainGets401() {
		Connector connector = aChainDeskConnector();
		answerJson(LOGIN_PATH, 200, "{\"session\": \"Session-" + UUID.randomUUID() + "\"}");
		answerJson(TOKEN_PATH, 401, "{\"error\": \"invalid_grant\"}");
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", 401)
			.containsEntry("step", "exchange");
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + LOGIN_PATH, "POST " + TOKEN_PATH);
	}

	/**
	 * The test request got the token, and the test, the read and the list of the owner show neither the token nor the
	 * protected value, and no log line does.
	 */
	@Test
	void connectorTestShowsNoTokenAndNoProtectedValueInAResponseOrTheLogWhenTheTestSendsAStep(CapturedOutput output) {
		Connector connector = aTokenDeskConnector();
		answerTheToken();
		answerTheStatus();

		MvcTestResult test = test(connector);
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());

		assertThat(headerAt(STATUS_PATH, "Authorization")).as("the header Authorization of the test request")
			.isEqualTo("Bearer " + token);
		assertThat(test).as("the test").hasStatusOk();
		assertThat(read).as("the read").hasStatusOk();
		assertThat(list).as("the list").hasStatusOk();
		String[] hidden = { token, connector.clientSecret() };
		Map<String, MvcTestResult> responses = Map.of("the test", test, "the read", read, "the list", list);
		responses.forEach((name, response) -> {
			assertThat(LoginRequests.bodyOf(response)).as("the body of %s", name).doesNotContain(hidden);
			assertThat(headerValuesOf(response)).as("the headers of %s", name).doesNotContain(hidden);
		});
		assertThat(output.getAll()).as("the log").doesNotContain(hidden);
	}

	/** The token endpoint answers with the token of the test. */
	private void answerTheToken() {
		answerJson(TOKEN_PATH, 200, "{\"access_token\": \"" + token + "\", \"token_type\": \"Bearer\"}");
	}

	/** The test operation gets the status code 200 without a body. */
	private static void answerTheStatus() {
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
	}

	/** Each {@code POST} to the path gets the status code and the JSON body. */
	private static void answerJson(String path, int statusCode, String body) {
		externalSystem.server().stubFor(post(urlPathEqualTo(path)).willReturn(
				aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body)));
	}

	/** The method and the path of each request at the external system, in the order of arrival. */
	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.server().findAll(anyRequestedFor(anyUrl())).stream()
			.map(request -> request.getMethod().getName() + " " + request.getUrl())
			.toList();
	}

	/** The value of the header in the 1 request to the path that the external system got. */
	private static String headerAt(String path, String name) {
		List<LoggedRequest> requests = externalSystem.server().findAll(anyRequestedFor(urlPathEqualTo(path)));
		assertThat(requests).as("the requests to %s at the external system", path).hasSize(1);
		return requests.get(0).getHeader(name);
	}

	/** The result in the body of the response to a test. */
	private static Map<String, Object> resultOf(MvcTestResult test) {
		return objectAt(test, "$");
	}

	/** The field {@code test} of the read of the owner, which must succeed. */
	private Map<String, Object> storedResultOf(Connector connector) {
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		assertThat(read).as("the read of the connector").hasStatusOk();
		return objectAt(read, "$.test");
	}

	/** The JSON object at the path of the body of the response. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> objectAt(MvcTestResult response, String path) {
		Object result = JsonPath.using(Configuration.defaultConfiguration().addOptions(Option.SUPPRESS_EXCEPTIONS))
			.parse(LoginRequests.bodyOf(response))
			.read(path);
		assertThat(result).as("the object at %s", path).isInstanceOf(Map.class);
		return (Map<String, Object>) result;
	}

	/** The value of each header of the response, 1 line for each value. */
	private static String headerValuesOf(MvcTestResult response) {
		List<String> values = new ArrayList<>();
		response.getResponse().getHeaderNames()
			.forEach(name -> values.addAll(response.getResponse().getHeaders(name)));
		return String.join("\n", values);
	}

	/** The external system got no request since the last reset, and the read gives the same stored result. */
	private void assertNoRequestAndKept(Connector connector, Map<String, Object> before) {
		assertThat(requestsAtTheExternalSystem()).as("the requests of the test").isEmpty();
		assertThat(storedResultOf(connector)).as("the stored result after the test").isEqualTo(before);
	}

	/** Replaces the invoker of the owner with an upload with {@code replace=true} of the file. */
	private void replaceTheInvoker(Connector connector, String file) {
		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, connector.owner().sessionJwt(),
				InvokerRequests.xmlFile(TOKEN_FILE_NAME, file));
		assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the upload")
			.containsExactly(connector.invokerKey());
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(replace), "$[0].result")).as("the result of the upload")
			.isEqualTo("replaced");
	}

	/**
	 * A connector of {@link InvokerFiles#tokenDesk(String)} with a test result, and an external system without a record
	 * of the requests of that test and without an answer.
	 *
	 * @param clientSecret the protected value of {@code clientSecret}
	 */
	private Connector aTestedTokenDeskConnector(String clientSecret) {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL), clientSecret);
		answerTheToken();
		answerTheStatus();
		assertThat(test(connector)).as("the first test").hasStatusOk();
		externalSystem.server().resetAll();
		return connector;
	}

	/** A connector of {@link InvokerFiles#chainDesk()}. */
	private Connector aChainDeskConnector() {
		return aConnectorOfANewOwner(CHAIN_FILE_NAME, InvokerFiles.chainDesk(), "Secret-" + UUID.randomUUID());
	}

	/** A connector of {@link InvokerFiles#tokenDesk(String)} with the URL <code>{url}/oauth/token</code> of the step. */
	private Connector aTokenDeskConnector() {
		return aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL), "Secret-" + UUID.randomUUID());
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker file, which has the items {@code url} and
	 * {@code clientSecret}, and its connector {@code Token Prod} with the URL of the external system as {@code url} and
	 * the protected value of {@code clientSecret}.
	 */
	private Connector aConnectorOfANewOwner(String fileName, String file, String clientSecret) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, fileName, file);
		Map<String, String> values = new HashMap<>();
		values.put("url", externalSystem.url());
		values.put("clientSecret", clientSecret);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Token Prod", invokerKey, values).toString()));
		return new Connector(owner, invokerKey, key, clientSecret);
	}

	private MvcTestResult test(Connector connector) {
		return ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner        the logged-in owner of the connector and of its invoker
	 * @param invokerKey   the invoker key
	 * @param key          the connector key
	 * @param clientSecret the protected value of {@code clientSecret}
	 */
	private record Connector(LoggedInUser owner, String invokerKey, String key, String clientSecret) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

}
