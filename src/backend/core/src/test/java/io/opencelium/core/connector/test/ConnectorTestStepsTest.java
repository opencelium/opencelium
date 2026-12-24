package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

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
import io.opencelium.core.user.store.UserDocument;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The result of a connector test gives the fixed message of its reason in {@code message}, and the response lists each
 * request of the test in {@code steps}, in its order: each authentication step and the test request, also each step
 * that a kept value made unnecessary, and after a repeat because of the status code 401 of a kept value, the requests
 * of the first attempt and then the requests of the repeat. Each entry has the fields {@code kind}, {@code id},
 * {@code name}, {@code outcome}, {@code statusCode}, {@code durationMs}, {@code reason} and {@code message}, also a
 * field with {@code null}. The message names the request and the items that it uses, and for a step without a full
 * response in {@code timeoutSeconds}, the host and the time limit. An OpenCelium user with {@code execute} and without
 * an access level on the invoker gets the same message and the same names and IDs. A request that a value makes incorrect
 * is not sent, and it is in the list as the last request, with {@code failed}. The read and the list show
 * {@code step}, {@code reason} and {@code message} of the last test, and not {@code steps}. No message, no response and
 * no log line holds a value of a protected item, a header or a body.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}, which records each request in the order of arrival.
 * The invokers of the tests are {@link InvokerFiles#tokenDesk(String)}, whose test operation {@code getStatus}
 * ({@code Get the status}, <code>GET {url}/status</code> with <code>Authorization: Bearer {accessToken}</code>) needs
 * the step {@code login} ({@code Get a token}, <code>POST {url}/oauth/token</code> with
 * <code>X-Client-Secret: {clientSecret}</code>, an error when the body has the field {@code error}),
 * {@link InvokerFiles#tokenDeskWithLifetime(String, String)}, whose step item {@code accessToken} has a lifetime of
 * 3600 seconds, and {@link InvokerFiles#chainDesk()}, whose test operation needs the step {@code exchange}
 * ({@code Exchange the session}), which needs the step {@code login} ({@code Log in}). Each connector has the URL of
 * the external system as {@code url} and a protected value of {@code clientSecret} that occurs in no other place.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorTestStepsTest {

	private static final String TOKEN_FILE_NAME = "token-desk.xml";

	private static final String CHAIN_FILE_NAME = "chain-desk.xml";

	private static final String TOKEN_PATH = "/oauth/token";

	private static final String LOGIN_PATH = "/oauth/login";

	private static final String STATUS_PATH = "/status";

	/** The URL of the step {@code login} of the token desk. */
	private static final String LOGIN_URL = "{url}" + TOKEN_PATH;

	/** The lifetime of the step item {@code accessToken} of the token desk, as the text of the attribute. */
	private static final String LIFETIME_TEXT = "3600";

	/** The fields of the response to a test. */
	private static final String[] RESPONSE_FIELDS = { "status", "testedAt", "reason", "statusCode", "step", "message",
			"steps" };

	/** The fields of the result of the last test in the read and in the list. */
	private static final String[] STORED_FIELDS = { "status", "testedAt", "reason", "statusCode", "step", "message" };

	/** The fields of an entry of {@code steps}. */
	private static final String[] ENTRY_FIELDS = { "kind", "id", "name", "outcome", "statusCode", "durationMs",
			"reason", "message" };

	private static final String TOKEN_DESK_STEP_NAME = "Get a token";

	private static final String TEST_NAME = "Get the status";

	/** The message of the status code 401 of the step {@code login} of the token desk. */
	private static final String LOGIN_401_MESSAGE = "The request \"Get a token\" got the status code 401. Examine the"
			+ " values of url and clientSecret.";

	/** The message of the status code 401 of the test request: the step item {@code accessToken} is not named. */
	private static final String TEST_401_MESSAGE = "The request \"Get the status\" got the status code 401. Examine the"
			+ " values of url.";

	/** The time that the token endpoint takes for its answer in the test of the time limit: more than 1 second. */
	private static final int SLOW_STEP_MILLIS = 3000;

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestStepsTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	MongoTemplate mongo;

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

	/** The hand test of the task: the token request gets 401, and the test sends no test request. */
	@Test
	void connectorTestGivesTheMessageAndTheStepAndListsOnlyTheFailedStepWhenTheStepGets401() {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL));
		answerJson(TOKEN_PATH, 401, "{\"error\": \"invalid_client\"}");
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsOnlyKeys(RESPONSE_FIELDS)
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", 401)
			.containsEntry("step", "login")
			.containsEntry("message", LOGIN_401_MESSAGE);
		assertSteps(test,
				Expected.failed("step", "login", TOKEN_DESK_STEP_NAME, 401, "status-code", LOGIN_401_MESSAGE));
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH);
	}

	/**
	 * The invoker lists the step {@code exchange} first, but the step references give the order {@code login},
	 * {@code exchange}, then the test request.
	 */
	@Test
	void connectorTestListsEachStepAndThenTheTestRequestInTheOrderOfTheStepReferencesWhenEachRequestSucceeds() {
		Connector connector = aConnectorOfANewOwner(CHAIN_FILE_NAME, InvokerFiles.chainDesk());
		answerJson(LOGIN_PATH, 200, "{\"session\": \"Session-" + UUID.randomUUID() + "\"}");
		answerTheToken(newToken());
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsOnlyKeys(RESPONSE_FIELDS)
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("step", null)
			.containsEntry("message", null);
		assertSteps(test, Expected.ok("step", "login", "Log in"),
				Expected.ok("step", "exchange", "Exchange the session"), Expected.ok("test", "getStatus", TEST_NAME));
	}

	/**
	 * The first test keeps the token. The second test uses the kept token and sends no token request, so it lists the
	 * step {@code login} as kept, without a status code, a duration, a reason and a message.
	 */
	@Test
	void connectorTestListsTheStepAsKeptWithoutStatusCodeAndDurationWhenTheTestUsesTheKeptValue() {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME,
				InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		answerTheToken(newToken());
		answerTheStatus();
		MvcTestResult first = test(connector);
		assertThat(first).as("the first test").hasStatusOk();
		assertSteps(first, Expected.ok("step", "login", TOKEN_DESK_STEP_NAME),
				Expected.ok("test", "getStatus", TEST_NAME));
		externalSystem.server().resetRequests();

		MvcTestResult second = test(connector);

		assertThat(second).as("the second test").hasStatusOk();
		assertThat(resultOf(second)).as("the result of the second test")
			.containsEntry("status", "ok")
			.containsEntry("message", null);
		assertSteps(second, Expected.kept("login", TOKEN_DESK_STEP_NAME), Expected.ok("test", "getStatus", TEST_NAME));
		assertThat(requestsAtTheExternalSystem()).as("the requests of the second test")
			.containsExactly("GET " + STATUS_PATH);
	}

	/**
	 * The first test keeps the first token. The external system then refuses the first token with 401 and gives a new
	 * token to the step. The second test lists the first attempt, the kept step and the refused test request, and then
	 * the repeat, the sent step and the test request.
	 */
	@Test
	void connectorTestListsTheFirstAttemptAndThenTheRepeatWhenTheTestRequestGets401WithTheKeptToken() {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME,
				InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		assertThat(test(connector)).as("the first test").hasStatusOk();
		answerTheToken(newToken());
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH))
			.withHeader(HttpHeaders.AUTHORIZATION, equalTo("Bearer " + firstToken))
			.willReturn(aResponse().withStatus(401)));
		externalSystem.server().resetRequests();

		MvcTestResult second = test(connector);

		assertThat(second).as("the second test").hasStatusOk();
		assertThat(resultOf(second)).as("the result of the second test")
			.containsEntry("status", "ok")
			.containsEntry("step", null)
			.containsEntry("message", null);
		assertSteps(second, Expected.kept("login", TOKEN_DESK_STEP_NAME),
				Expected.failed("test", "getStatus", TEST_NAME, 401, "status-code", TEST_401_MESSAGE),
				Expected.ok("step", "login", TOKEN_DESK_STEP_NAME), Expected.ok("test", "getStatus", TEST_NAME));
		assertThat(requestsAtTheExternalSystem()).as("the requests of the second test")
			.containsExactly("GET " + STATUS_PATH, "POST " + TOKEN_PATH, "GET " + STATUS_PATH);
	}

	/**
	 * The step {@code login} succeeds, and the test request gets 401, so no authentication step failed. The value of the
	 * step item, the token, is in the test request and in no response and no log line.
	 */
	@Test
	void connectorTestGivesTheMessageOfTheTestRequestWithoutAStepWhenTheTestRequestGets401AfterTheStep(
			CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL));
		String token = newToken();
		answerTheToken(token);
		answerTheStatusWith(401);

		MvcTestResult test = test(connector);
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsOnlyKeys(RESPONSE_FIELDS)
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", 401)
			.containsEntry("step", null)
			.containsEntry("message", TEST_401_MESSAGE);
		assertSteps(test, Expected.ok("step", "login", TOKEN_DESK_STEP_NAME),
				Expected.failed("test", "getStatus", TEST_NAME, 401, "status-code", TEST_401_MESSAGE));
		assertThat(externalSystem.server().findAll(anyRequestedFor(urlPathEqualTo(STATUS_PATH))).stream()
			.map(request -> request.getHeader(HttpHeaders.AUTHORIZATION))
			.toList()).as("the header Authorization of the test request").containsExactly("Bearer " + token);
		assertThat(read).as("the read").hasStatusOk();
		assertThat(LoginRequests.bodyOf(test)).as("the body of the test").doesNotContain(token);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(token);
		assertThat(output.getAll()).as("the log").doesNotContain(token);
	}

	/**
	 * The connector has the time limit of 1 second, and the token endpoint answers after {@value #SLOW_STEP_MILLIS}
	 * milliseconds. The step gets no full response, so the test gives {@code down} with the reason {@code timeout},
	 * without a status code and a duration, and the message names the host of the step and the time limit.
	 */
	@Test
	void connectorTestGivesTheMessageWithTheHostAndTheTimeLimitWhenTheStepGetsNoFullResponseInTime() {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL),
				"Secret-" + UUID.randomUUID(), body -> body.put("timeoutSeconds", 1));
		externalSystem.server().stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"access_token\": \"" + newToken() + "\"}")
			.withFixedDelay(SLOW_STEP_MILLIS)));
		answerTheStatus();
		String message = "The request \"Get a token\" got no full response from the host 127.0.0.1 in 1 seconds."
				+ " Examine the host and the time limit of the connector.";

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsOnlyKeys(RESPONSE_FIELDS)
			.containsEntry("status", "down")
			.containsEntry("reason", "timeout")
			.containsEntry("statusCode", null)
			.containsEntry("step", "login")
			.containsEntry("message", message);
		assertSteps(test, Expected.withoutResponse("step", "login", TOKEN_DESK_STEP_NAME, "timeout", message));
	}

	/**
	 * The token of the step {@code login} has a line break and goes into the header {@code Authorization} of the test
	 * request. No authentication step failed, so {@code step} is {@code null}. The message names the path of the token, and
	 * the token is in no response and no log line.
	 */
	@Test
	void connectorTestGivesIncorrectValueAndListsTheTestRequestWithoutASendWhenTheTokenHasALineBreak(
			CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL));
		String token = newToken();
		answerTheToken(token + "\\r\\nX-Injected: 1");
		answerTheStatus();
		String message = "The request \"Get the status\" was not sent, because a value has a character that a header cannot"
				+ " have, or is above a limit. Examine the values of url, and the values that the authentication steps"
				+ " give at body.$.access_token.";

		MvcTestResult test = test(connector);
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsOnlyKeys(RESPONSE_FIELDS)
			.containsEntry("status", "down")
			.containsEntry("reason", "incorrect-value")
			.containsEntry("statusCode", null)
			.containsEntry("step", null)
			.containsEntry("message", message);
		assertSteps(test, Expected.ok("step", "login", TOKEN_DESK_STEP_NAME),
				Expected.withoutResponse("test", "getStatus", TEST_NAME, "incorrect-value", message));
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH);
		assertThat(read).as("the read").hasStatusOk();
		assertThat(objectAt(read, "$.test")).as("the result of the read")
			.containsOnlyKeys(STORED_FIELDS)
			.containsEntry("status", "down")
			.containsEntry("reason", "incorrect-value")
			.containsEntry("message", message);
		assertThat(LoginRequests.bodyOf(test)).as("the body of the test").doesNotContain(token);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(token);
		assertThat(output.getAll()).as("the log").doesNotContain(token);
	}

	/**
	 * The protected value of {@code clientSecret} has a line break and goes into a header of the step {@code login}, so
	 * core sends no request at all, and {@code step} names the step.
	 */
	@Test
	void connectorTestGivesIncorrectValueAndTheStepWhenAConnectorValueWithALineBreakGoesIntoAHeaderOfTheStep(
			CapturedOutput output) {
		String clientSecret = "Secret-" + UUID.randomUUID();
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL),
				clientSecret + "\n");
		answerTheToken(newToken());
		answerTheStatus();
		String message = "The request \"Get a token\" was not sent, because a value has a character that a header cannot"
				+ " have, or is above a limit. Examine the values of url and clientSecret.";

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsOnlyKeys(RESPONSE_FIELDS)
			.containsEntry("status", "down")
			.containsEntry("reason", "incorrect-value")
			.containsEntry("statusCode", null)
			.containsEntry("step", "login")
			.containsEntry("message", message);
		assertSteps(test,
				Expected.withoutResponse("step", "login", TOKEN_DESK_STEP_NAME, "incorrect-value", message));
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system").isEmpty();
		assertThat(LoginRequests.bodyOf(test)).as("the body of the test").doesNotContain(clientSecret);
		assertThat(output.getAll()).as("the log").doesNotContain(clientSecret);
	}

	/**
	 * The owner shares the connector with {@code execute} to a second OpenCelium user, who has no access level on the
	 * invoker. The failed step of the test of that user gives the same message, with the name of the step and its items,
	 * and {@code steps} gives the step ID and the name of the step.
	 */
	@Test
	void connectorTestGivesTheMessageAndTheStepWithItsNameWhenTheSenderHasExecuteAndNoAccessLevelOnTheInvoker() {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL));
		LoggedInUser sender = aUserWithExecuteAndNoAccessLevelOnTheInvoker(connector);
		answerJson(TOKEN_PATH, 401, "{\"error\": \"invalid_client\"}");
		answerTheStatus();

		MvcTestResult test = ConnectorRequests.test(mvc, sender.sessionJwt(), connector.key());

		assertThat(test).as("the test of the user with execute").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsOnlyKeys(RESPONSE_FIELDS)
			.containsEntry("status", "auth-failed")
			.containsEntry("step", "login")
			.containsEntry("message", LOGIN_401_MESSAGE);
		assertSteps(test,
				Expected.failed("step", "login", TOKEN_DESK_STEP_NAME, 401, "status-code", LOGIN_401_MESSAGE));
	}

	/**
	 * As {@link #connectorTestGivesTheMessageAndTheStepWithItsNameWhenTheSenderHasExecuteAndNoAccessLevelOnTheInvoker()},
	 * but the step succeeds and the test request gets 401: the message names the test request, and {@code steps} gives
	 * the ID of the test operation and its name.
	 */
	@Test
	void connectorTestGivesTheMessageAndTheIdOfTheTestOperationWhenTheSenderHasExecuteAndNoAccessLevelOnTheInvoker() {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL));
		LoggedInUser sender = aUserWithExecuteAndNoAccessLevelOnTheInvoker(connector);
		answerTheToken(newToken());
		answerTheStatusWith(401);

		MvcTestResult test = ConnectorRequests.test(mvc, sender.sessionJwt(), connector.key());

		assertThat(test).as("the test of the user with execute").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsOnlyKeys(RESPONSE_FIELDS)
			.containsEntry("status", "auth-failed")
			.containsEntry("step", null)
			.containsEntry("message", TEST_401_MESSAGE);
		assertSteps(test, Expected.ok("step", "login", TOKEN_DESK_STEP_NAME),
				Expected.failed("test", "getStatus", TEST_NAME, 401, "status-code", TEST_401_MESSAGE));
	}

	/** The read and the list of the owner after the hand test of the task. */
	@Test
	void readAndListShowTheStepTheReasonAndTheMessageButNoStepsWhenAStepOfTheLastTestFailed() {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL));
		answerJson(TOKEN_PATH, 401, "{\"error\": \"invalid_client\"}");
		answerTheStatus();
		assertThat(test(connector)).as("the test").hasStatusOk();

		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());

		assertThat(read).as("the read").hasStatusOk();
		assertThat(list).as("the list").hasStatusOk();
		Map<String, Object> ofTheRead = objectAt(read, "$.test");
		Map<String, Object> ofTheList = resultInTheListOf(list, connector.key());
		Map.of("the result of the read", ofTheRead, "the result of the list", ofTheList)
			.forEach((description, result) -> assertThat(result).as(description)
				.containsOnlyKeys(STORED_FIELDS)
				.containsEntry("status", "auth-failed")
				.containsEntry("reason", "status-code")
				.containsEntry("statusCode", 401)
				.containsEntry("step", "login")
				.containsEntry("message", LOGIN_401_MESSAGE));
		assertThat(fieldsNamedSteps(read)).as("the fields steps of the read").isEmpty();
		assertThat(fieldsNamedSteps(list)).as("the fields steps of the list").isEmpty();
	}

	/**
	 * The protected value of {@code clientSecret}, a header of the response of the step and its body each hold a marker
	 * that occurs in no other place. The test request is not sent. The message names the request, the path and the items
	 * of the invoker, and the test, the read, the list and the log hold no marker.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failedStepsWithMarkers")
	void connectorTestShowsTheMessageButNoValueNoHeaderAndNoBodyInAResponseOrTheLogWhenTheStepFails(String form,
			int statusCode, String bodyFormat, String reason, String message, CapturedOutput output) {
		String clientSecret = "Secret-" + UUID.randomUUID();
		String headerMarker = "Header-" + UUID.randomUUID();
		String bodyMarker = "Body-" + UUID.randomUUID();
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME, InvokerFiles.tokenDesk(LOGIN_URL), clientSecret);
		externalSystem.server().stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(statusCode)
			.withHeader("Content-Type", "application/json")
			.withHeader("X-Marker", headerMarker)
			.withBody(bodyFormat.formatted(bodyMarker))));
		answerTheStatus();

		MvcTestResult test = test(connector);
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());

		assertThat(test).as("the test").hasStatusOk();
		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", reason)
			.containsEntry("step", "login")
			.containsEntry("message", message);
		assertSteps(test, Expected.failed("step", "login", TOKEN_DESK_STEP_NAME, statusCode, reason, message));
		assertThat(read).as("the read").hasStatusOk();
		assertThat(list).as("the list").hasStatusOk();
		String[] hidden = { clientSecret, headerMarker, bodyMarker };
		Map.of("the test", test, "the read", read, "the list", list)
			.forEach((name, response) -> assertThat(LoginRequests.bodyOf(response)).as("the body of %s", name)
				.doesNotContain(hidden));
		assertThat(output.getAll()).as("the log").doesNotContain(hidden);
	}

	/**
	 * Each argument: a description, the status code of the step, its body with {@code %s} for the marker, the reason and
	 * the message.
	 */
	static Stream<Arguments> failedStepsWithMarkers() {
		return Stream.of(
				arguments("the status code 401", 401, "{\"error\": \"%s\"}", "status-code", LOGIN_401_MESSAGE),
				arguments("an error condition", 200, "{\"error\": \"%s\", \"access_token\": \"T-1\"}",
						"error-condition",
						"An error condition of the request \"Get a token\" applies at body.$.error. Examine the values"
								+ " of url and clientSecret."),
				arguments("no value", 200, "{\"access_token\": {\"value\": \"%s\"}}", "no-value",
						"The response to the request \"Get a token\" has no value at body.$.access_token. Examine the"
								+ " values of url and clientSecret."));
	}

	/**
	 * The field {@code steps} of the response to a test lists the expected entries in their order. Each entry has each
	 * field, also a field with {@code null}; a timed entry has a whole number of 0 or more as {@code durationMs}, and
	 * each other entry has {@code null}.
	 */
	private static void assertSteps(MvcTestResult test, Expected... expected) {
		List<Map<String, Object>> steps = stepsOf(test);
		assertThat(steps).as("the entries of steps").hasSize(expected.length);
		for (int i = 0; i < expected.length; i++) {
			Expected entry = expected[i];
			String description = "the entry " + (i + 1) + " of steps";
			assertThat(steps.get(i)).as(description)
				.containsOnlyKeys(ENTRY_FIELDS)
				.containsEntry("kind", entry.kind())
				.containsEntry("id", entry.id())
				.containsEntry("name", entry.name())
				.containsEntry("outcome", entry.outcome())
				.containsEntry("statusCode", entry.statusCode())
				.containsEntry("reason", entry.reason())
				.containsEntry("message", entry.message());
			Object durationMs = steps.get(i).get("durationMs");
			if (entry.timed()) {
				assertThat(durationMs).as("durationMs of %s", description).isInstanceOf(Number.class);
				assertThat(((Number) durationMs).longValue()).as("durationMs of %s", description)
					.isGreaterThanOrEqualTo(0);
			}
			else {
				assertThat(durationMs).as("durationMs of %s", description).isNull();
			}
		}
	}

	/** The field {@code steps} of the response to a test, which must be a list of objects. */
	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> stepsOf(MvcTestResult test) {
		Object steps = JsonPath.using(Configuration.defaultConfiguration().addOptions(Option.SUPPRESS_EXCEPTIONS))
			.parse(LoginRequests.bodyOf(test))
			.read("$.steps");
		assertThat(steps).as("the field steps of the test").isInstanceOf(List.class);
		List<Object> entries = (List<Object>) steps;
		entries.forEach(entry -> assertThat(entry).as("an entry of steps").isInstanceOf(Map.class));
		return (List<Map<String, Object>>) steps;
	}

	/** The field {@code test} of the 1 entry of the list with the connector key. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> resultInTheListOf(MvcTestResult list, String key) {
		List<Object> results = JsonPath.read(LoginRequests.bodyOf(list), "$[?(@.key == '" + key + "')].test");
		assertThat(results).as("the results of the entries of the list with the key %s", key).hasSize(1);
		assertThat(results.get(0)).as("the result of the entry of the list").isInstanceOf(Map.class);
		return (Map<String, Object>) results.get(0);
	}

	/** The value of each field {@code steps} at each depth of the body of the response. */
	private static List<Object> fieldsNamedSteps(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$..steps");
	}

	/** The token endpoint answers with the token. */
	private static void answerTheToken(String token) {
		answerJson(TOKEN_PATH, 200, "{\"access_token\": \"" + token + "\", \"token_type\": \"Bearer\"}");
	}

	/** The test operation gets the status code 200 without a body. */
	private static void answerTheStatus() {
		answerTheStatusWith(200);
	}

	/** Each test request gets the status code without a body. */
	private static void answerTheStatusWith(int statusCode) {
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)));
	}

	/** Each {@code POST} to the path gets the status code and the JSON body; the last answer of a path applies. */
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

	/** The result in the body of the response to a test. */
	private static Map<String, Object> resultOf(MvcTestResult test) {
		return objectAt(test, "$");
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

	/** A token that occurs in no other place. */
	private static String newToken() {
		return "Token-" + UUID.randomUUID();
	}

	private MvcTestResult test(Connector connector) {
		return ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
	}

	/** {@link #aConnectorOfANewOwner(String, String, String)} with a protected value that occurs in no other place. */
	private Connector aConnectorOfANewOwner(String fileName, String file) {
		return aConnectorOfANewOwner(fileName, file, "Secret-" + UUID.randomUUID());
	}

	/** {@link #aConnectorOfANewOwner(String, String, String, Consumer)} without more fields in the body of the make. */
	private Connector aConnectorOfANewOwner(String fileName, String file, String clientSecret) {
		return aConnectorOfANewOwner(fileName, file, clientSecret, body -> {
		});
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker file, which has the items {@code url} and
	 * {@code clientSecret}, and its connector {@code Token Prod} with the URL of the external system as {@code url} and
	 * the protected value of {@code clientSecret}.
	 *
	 * @param moreFields adds more fields to the body of the make, for example {@code timeoutSeconds}
	 */
	private Connector aConnectorOfANewOwner(String fileName, String file, String clientSecret,
			Consumer<ObjectNode> moreFields) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, fileName, file);
		Map<String, String> values = new HashMap<>();
		values.put("url", externalSystem.url());
		values.put("clientSecret", clientSecret);
		ObjectNode body = ConnectorRequests.body("Token Prod", invokerKey, values);
		moreFields.accept(body);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
		return new Connector(owner, invokerKey, key);
	}

	/**
	 * A new OpenCelium user, logged in, with the access level {@code execute} on the connector through a share of the
	 * owner, and without an access level on the invoker of the connector.
	 */
	private LoggedInUser aUserWithExecuteAndNoAccessLevelOnTheInvoker(Connector connector) {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		assertThat(ConnectorRequests.share(mvc, connector.owner().sessionJwt(), connector.key(),
				InvokerRequests.shareBody(usernameOf(user), "execute")))
			.as("the share of the connector with execute").hasStatusOk();
		LoginRequests.assertProblem(InvokerRequests.read(mvc, user.sessionJwt(), connector.invokerKey()),
				HttpStatus.NOT_FOUND, "invoker-not-found");
		return user;
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner      the logged-in owner of the connector and of its invoker
	 * @param invokerKey the invoker key
	 * @param key        the connector key
	 */
	private record Connector(LoggedInUser owner, String invokerKey, String key) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

	/**
	 * An expected entry of {@code steps}.
	 *
	 * @param kind       {@code step} or {@code test}
	 * @param id         the step ID, or the ID of the test operation
	 * @param name       the name, or {@code null}
	 * @param outcome    {@code ok}, {@code kept} or {@code failed}
	 * @param statusCode the status code, or {@code null}
	 * @param timed      {@code true} when {@code durationMs} is a number, {@code false} when it is {@code null}
	 * @param reason     the reason, or {@code null}
	 * @param message    the message, or {@code null}
	 */
	private record Expected(String kind, String id, String name, String outcome, Integer statusCode, boolean timed,
			String reason, String message) {

		/** A request with the status code 200 and a duration, without a reason and a message. */
		static Expected ok(String kind, String id, String name) {
			return new Expected(kind, id, name, "ok", 200, true, null, null);
		}

		/** A step that a kept value made unnecessary: no status code, no duration, no reason and no message. */
		static Expected kept(String id, String name) {
			return new Expected("step", id, name, "kept", null, false, null, null);
		}

		/** A request that got a full response with the status code and failed with the reason and the message. */
		static Expected failed(String kind, String id, String name, int statusCode, String reason, String message) {
			return new Expected(kind, id, name, "failed", statusCode, true, reason, message);
		}

		/**
		 * A request that was not sent or got no full response, and failed with the reason and the message: no status code,
		 * no duration.
		 */
		static Expected withoutResponse(String kind, String id, String name, String reason, String message) {
			return new Expected(kind, id, name, "failed", null, false, reason, message);
		}

	}

}
