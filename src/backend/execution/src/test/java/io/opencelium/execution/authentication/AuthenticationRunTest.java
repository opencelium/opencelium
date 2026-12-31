package io.opencelium.execution.authentication;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.Notifier;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.authentication.LastRequest.Answer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.HeldSizes;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestOutcome.Reason;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.request.StepItemValues;
import io.opencelium.execution.testsupport.fake.FakeTurn;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The run of the authentication steps of 1 request sends each authentication step that the request of the operation
 * needs, before that request, and gives the values of the step items of a step to the next requests. The request needs
 * a step when it names a step item of the step, directly or through a computed item, and also when the request of a
 * needed step names one. The step references give the order, not the list of the steps, and the run sends no step that
 * the request does not need, also when that step has an address that the connector does not accept.
 * <p>
 * Before the first send, the run compares the address of each needed step and of the operation with the accepted
 * addresses. A new address or no address ends the run without a request and without a read of the protected values. A
 * step value that moves the address of the final URL of a later request gives no address, and the run does not send
 * that request.
 * <p>
 * A failed step ends the run: a status code outside {@code 2XX}, an error condition, a step reference that finds no
 * value, and a failure of the connection. The run asks only for the values of the step items that a request of the run
 * names, so a step item that no request names gives no failure. The run gives each sent request in its order with its
 * step ID, its reason and its status code, and the failed step is the last one; when each step succeeds, the request
 * of the operation is the last one, without a step ID. Each request of the run goes through the proxy of the
 * connector with the proxy username and the proxy password.
 * <p>
 * A step item with a {@code lifetime} can have a kept value. The run asks the kept values only for the step items with a
 * lifetime that a request of the run names, and only after the comparison of the addresses. A valid kept value gives
 * the request its value and the run sends no step for it. After the response of a step, the run gives the value of each
 * of its step items with a lifetime to the kept values, with the number of seconds of the invoker or the number that the
 * response gives; a response without a whole number from 1 to 2147483647 gives no lifetime and fails no step, and a
 * failed step gives no value. A value never stays without the outcome of its request: when a step value moves the
 * address of a later step, the run drops the values, and when the request of the operation has no address or fails
 * with an exception, the run ends the values that the steps kept, and not when that request has an outcome.
 * <p>
 * A value with a line break in a header makes its request incorrect. The run does not send that request and no request
 * after it, and it lists the request as the last one, failed with {@code INCORRECT_VALUE}, without a status code and a
 * duration. The facts name its items and the paths of the step references that it uses. The value can come from the
 * response of a step or from the connector. The run keeps no value of a step then.
 * <p>
 * A request that names a kept value, directly or through a computed item, and gets the status code 401 ends the kept
 * values. The run then asks the kept values again, sends the steps that they no longer make unnecessary, and sends the
 * requests again, 1 time for each run. The outcome lists the requests of the first attempt, with the request that got
 * 401, and then the requests of the repeat. A second 401 gives no further repeat, and neither the status code 403 nor
 * 401 for a value of a step of the run gives one.
 * <p>
 * The outcome also lists each step that a kept value made unnecessary, as kept, at its place in the order of the step
 * references, also in the first attempt before a repeat. A step that only a kept step needs is no request of the run,
 * and the outcome does not list it. Each request has the ID and the name of its step or operation, the time until its
 * full response, which a kept step and a request without a response do not have. Only a failed request has facts, which
 * its message can name: the host of the request URL, its public and protected items, also through a computed item, and
 * the paths of the step references for no value or of the error conditions for an error condition.
 * <p>
 * The external system is a WireMock server on the loopback address with a free port, which records each request in the
 * order of arrival. The connector has the public value {@code url}, the URL of the external system, the protected value
 * {@code clientSecret}, and the accepted address of the URL of the external system. The step {@code login} is
 * <code>POST {url}/oauth/token</code> with the header <code>X-Client-Secret: {clientSecret}</code>, and its response
 * 200 is an error when the body has the field {@code error}. The operation {@code getStatus} is
 * <code>GET {url}/status</code>.
 */
class AuthenticationRunTest {

	private static final RequestLimits LIMITS = new RequestLimits(Duration.ofSeconds(10), true, 10L * 1024 * 1024);

	private static final String TOKEN_PATH = "/oauth/token";

	private static final String LOGIN_PATH = "/oauth/login";

	private static final String ADMIN_TOKEN_PATH = "/admin/token";

	private static final String STATUS_PATH = "/status";

	private static final String PROXY_USERNAME = "oc-proxy";

	/** The time that the token endpoint takes for its answer in the test of the duration of a request. */
	private static final int STEP_DELAY_MILLIS = 300;

	/** The name of the step {@code login} in the tests of the name of a request. */
	private static final String LOGIN_NAME = "Get a token";

	/** The response 200 of a step, which is an error when its body has the field {@code error}. */
	private static final List<Response> ERROR_EXISTS = List
		.of(new Response("200", null, null, List.of(new ErrorCondition("body.$.error", true, null, null))));

	private static final List<Response> OK = List.of(new Response("200", null, null, null));

	private static WireMockServer externalSystem;

	/** The default threads of the evaluations of the error conditions, as the application makes them. */
	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final AuthenticationRun run = new AuthenticationRun(new RequestBuilder(),
			new RequestClient(EVALUATION_THREADS));

	/** The token of the step {@code login}, new for each test. */
	private final String token = "Token-" + UUID.randomUUID();

	/** The protected value of {@code clientSecret}, new for each test. */
	private final String clientSecret = "Secret-" + UUID.randomUUID();

	/** The protected values of the connector, with the number of reads. */
	private final RecordingValues protectedValues = new RecordingValues();

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().notifier(new Silent()));
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheAnswersAndTheRequests() {
		externalSystem.resetAll();
	}

	@Test
	void runSendsTheStepFirstAndGivesTheTokenToTheOperationWhenAHeaderOfTheOperationNamesAStepItem() {
		answerTheToken();
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector());

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(clientSecret, headerAt(TOKEN_PATH, "X-Client-Secret"), "the secret of the step"),
				() -> assertEquals("Bearer " + token, headerAt(STATUS_PATH, "Authorization"),
						"the header Authorization of the operation"));
	}

	/** The header of the operation names the computed item {@code bearer}, which names the step item. */
	@Test
	void runSendsTheStepFirstAndGivesTheTokenToTheOperationWhenTheOperationUsesAStepItemThroughAComputedItem() {
		answerTheToken();
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("{bearer}"), List.of(login()), connector());

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem());
		assertEquals("Bearer " + token, headerAt(STATUS_PATH, "Authorization"),
				"the header Authorization of the operation");
	}

	/** The header of the operation names 2 step items of the step {@code login}. */
	@Test
	void runSendsTheStepOnceWhenTheOperationNamesTwoStepItemsOfTheStep() {
		answerTheToken();
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("{tokenType} {accessToken}"), List.of(login()), connector());

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem());
		assertEquals("Bearer " + token, headerAt(STATUS_PATH, "Authorization"),
				"the header Authorization of the operation");
	}

	/**
	 * The step {@code exchange} sends the step item {@code sessionId} of the step {@code session}, and the operation
	 * names the step item of {@code exchange}. The list of the steps has {@code exchange} first, but the step references
	 * give the order: {@code session}, {@code exchange}, then the operation.
	 */
	@Test
	void runSendsTheStepsInTheOrderOfTheStepReferencesWhenTheRequestOfAStepNamesAStepItemOfAnotherStep() {
		String session = "Session-" + UUID.randomUUID();
		answerJson(LOGIN_PATH, 200, "{\"session\": \"" + session + "\"}");
		answerTheToken();
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {exchangedToken}"), List.of(exchange(), session()),
				connector());

		assertEquals(List.of(new Requested("session", null, 200),
				new Requested("exchange", null, 200), new Requested(null, null, 200)), sentRequestsOf(outcome));
		assertEquals(List.of("POST " + LOGIN_PATH, "POST " + TOKEN_PATH, "GET " + STATUS_PATH),
				requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(session, headerAt(TOKEN_PATH, "X-Session"), "the session of the step exchange"),
				() -> assertEquals("Bearer " + token, headerAt(STATUS_PATH, "Authorization"),
						"the header Authorization of the operation"));
	}

	/** The step {@code adminLogin} gives the step item {@code adminToken}, which the operation does not name. */
	@Test
	void runSendsNoStepThatTheOperationDoesNotNeedWhenTheInvokerHasAnotherStep() {
		answerTheToken();
		answerJson(ADMIN_TOKEN_PATH, 200, "{\"access_token\": \"Admin-" + UUID.randomUUID() + "\"}");
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"),
				List.of(adminLogin("{url}" + ADMIN_TOKEN_PATH), login()), connector());

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem());
	}

	@Test
	void runSendsOnlyTheOperationWhenTheOperationNamesNoStepItem() {
		answerTheToken();
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Static"), List.of(login()), connector());

		assertEquals(List.of(new Requested(null, null, 200)), sentRequestsOf(outcome));
		assertEquals(List.of("GET " + STATUS_PATH), requestsAtTheExternalSystem());
	}

	/**
	 * The step {@code adminLogin} sends to the same server under the host name {@code localhost}, a new address. The
	 * operation does not need it, so its address does not stop the run.
	 */
	@Test
	void runSendsTheRequestsWhenAStepThatTheOperationDoesNotNeedHasANewAddress() {
		answerTheToken();
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"),
				List.of(login(), adminLogin(localhostUrl() + ADMIN_TOKEN_PATH)), connector());

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem());
	}

	/**
	 * The new address is the same server under the host name {@code localhost}, so a request that the run sends by
	 * mistake reaches the external system.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("runsWithANewAddress")
	void runGivesTheNewAddressAndSendsNoRequestAndReadsNoProtectedValueWhenANeededRequestHasANewAddress(String form,
			String stepUrl, String operationUrl) {
		answerTheToken();
		answerTheStatus();
		Operation operation = new Operation("getStatus", "Get the status", null, new Request("GET", operationUrl,
				List.of(), List.of(new Header("Authorization", null, "Bearer {accessToken}")), null), null, OK);

		RunOutcome outcome = runOf(operation, List.of(login(stepUrl)), connector());

		assertEquals(new RunOutcome.NewAddress(new RequestAddress("http", "localhost", externalSystem.port())),
				outcome);
		assertEquals(List.of(), requestsAtTheExternalSystem());
		assertEquals(0, protectedValues.calls(), "the reads of the protected values");
	}

	static Stream<Arguments> runsWithANewAddress() {
		return Stream.of(
				arguments("the step has a new address", localhostUrl() + TOKEN_PATH, "{url}" + STATUS_PATH),
				arguments("the operation has a new address", "{url}" + TOKEN_PATH, localhostUrl() + STATUS_PATH));
	}

	/**
	 * A private item in the host gives no address, also when its value is the host of the external system, so a
	 * request that the run sends by mistake reaches the external system.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("runsWithoutAnAddress")
	void runGivesNoAddressAndSendsNoRequestAndReadsNoProtectedValueWhenANeededRequestHasNoAddress(String form,
			String stepUrl, String operationUrl) {
		answerTheToken();
		answerTheStatus();
		Operation operation = new Operation("getStatus", "Get the status", null, new Request("GET", operationUrl,
				List.of(), List.of(new Header("Authorization", null, "Bearer {accessToken}")), null), null, OK);

		RunOutcome outcome = runOf(operation, List.of(login(stepUrl)), connector());

		assertEquals(new RunOutcome.NoAddress(), outcome);
		assertEquals(List.of(), requestsAtTheExternalSystem());
		assertEquals(0, protectedValues.calls(), "the reads of the protected values");
	}

	static Stream<Arguments> runsWithoutAnAddress() {
		String port = String.valueOf(externalSystem.port());
		return Stream.of(
				arguments("a computed item in the host of the step", "http://{stepHost}:" + port + TOKEN_PATH,
						"{url}" + STATUS_PATH),
				arguments("a step item in the host of the operation", "{url}" + TOKEN_PATH,
						"http://{instanceHost}:" + port + STATUS_PATH));
	}

	/**
	 * The step item is in the user information of the URL of the operation, so the URL has the accepted address before
	 * the step. The token moves the host to {@code localhost}, the same server, so a request that the run sends by
	 * mistake reaches the external system at {@code /moved}.
	 */
	@Test
	void runGivesNoAddressAndDoesNotSendTheOperationWhenAStepValueMovesTheAddressOfTheOperationUrl() {
		answerJson(TOKEN_PATH, 200, tokenBody("\"localhost:" + externalSystem.port() + "/moved?\""));
		answerTheStatus();
		Operation operation = new Operation("getStatus", "Get the status", null,
				new Request("GET", "http://{accessToken}@127.0.0.1:" + externalSystem.port() + STATUS_PATH, List.of(),
						List.of(), null),
				null, OK);

		RunOutcome outcome = runOf(operation, List.of(login()), connector());

		assertEquals(new RunOutcome.NoAddress(), outcome);
		assertEquals(List.of("POST " + TOKEN_PATH), requestsAtTheExternalSystem());
	}

	/** The run ends at the failed step, and the external system gets no request of the operation. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failedSteps")
	void runEndsAtTheFailedStepAndDoesNotSendTheOperationWhenTheStepFails(String form, ResponseDefinitionBuilder answer,
			Reason reason, Integer statusCode) {
		externalSystem.stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(answer));
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector());

		assertEquals(List.of(new Requested("login", reason, statusCode)), sentRequestsOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH), requestsAtTheExternalSystem());
	}

	static Stream<Arguments> failedSteps() {
		return Stream.of(arguments("the status code 401", aResponse().withStatus(401), Reason.STATUS_CODE, 401),
				arguments("the status code 403", aResponse().withStatus(403), Reason.STATUS_CODE, 403),
				arguments("the status code 404", aResponse().withStatus(404), Reason.STATUS_CODE, 404),
				arguments("the status code 500", aResponse().withStatus(500), Reason.STATUS_CODE, 500),
				arguments("an error condition",
						json(200, "{\"error\": \"locked\", " + tokenBody("\"T-1\"").substring(1)),
						Reason.ERROR_CONDITION, 200),
				arguments("no value", json(200, tokenBody("null")), Reason.NO_VALUE, 200),
				arguments("a failure of the connection", aResponse().withFault(Fault.EMPTY_RESPONSE),
						Reason.NO_CONNECTION, null));
	}

	/** The step succeeds and the operation gets 401, so the failed request is the operation, without a step ID. */
	@Test
	void runGivesTheOutcomeOfTheOperationLastWhenTheStepSucceedsAndTheOperationGets401() {
		answerTheToken();
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(401)));

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector());

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, Reason.STATUS_CODE, 401)),
				sentRequestsOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem());
	}

	/**
	 * The run asks for the values of the step items that a request of the run names, only. The response of the step
	 * {@code login} has no field {@code token_type} and no field {@code host}, but the operation names neither
	 * {@code tokenType} nor {@code instanceHost}, so the step does not fail.
	 */
	@Test
	void runSendsTheOperationWithTheTokenWhenTheStepResponseHasNoValueForAStepItemThatNoRequestNames() {
		answerJson(TOKEN_PATH, 200, "{\"access_token\": \"" + token + "\"}");
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector());

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem());
		assertEquals("Bearer " + token, headerAt(STATUS_PATH, "Authorization"),
				"the header Authorization of the operation");
	}

	/** The first step of the chain fails, so the run sends neither the second step nor the operation. */
	@Test
	void runSendsNoLaterStepWhenTheFirstStepOfAChainFails() {
		answerJson(LOGIN_PATH, 401, "{\"error\": \"unknown client\"}");
		answerTheToken();
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {exchangedToken}"), List.of(exchange(), session()),
				connector());

		assertEquals(List.of(new Requested("session", Reason.STATUS_CODE, 401)),
				sentRequestsOf(outcome));
		assertEquals(List.of("POST " + LOGIN_PATH), requestsAtTheExternalSystem());
	}

	/**
	 * The proxy needs the proxy username and the proxy password in each request. The request client zeroes the proxy
	 * password after each send, so each request needs a new proxy of the connector.
	 */
	@Test
	void runSendsEachRequestThroughTheProxyWithTheProxyCredentialsWhenTheConnectorHasAProxy() {
		answerTheToken();
		answerTheStatus();
		String proxyPassword = "Proxy-" + UUID.randomUUID();
		try (TestProxy proxy = new TestProxy()) {
			proxy.requireCredentials(PROXY_USERNAME, proxyPassword);
			ConnectorParts connector = new ConnectorParts(publicValues(), accepted(), protectedValues, LIMITS,
					() -> Optional.of(new RequestProxy(new ProxyAddress("127.0.0.1", proxy.port()), PROXY_USERNAME,
							proxyPassword.getBytes(StandardCharsets.UTF_8), List.of())));

			RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector);

			assertEquals(
					List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
					sentRequestsOf(outcome));
			List<ProxyRequest> requests = proxy.requests();
			assertEquals(List.of("POST " + externalSystemUrl() + TOKEN_PATH, "GET " + externalSystemUrl() + STATUS_PATH),
					requests.stream().map(request -> request.method() + " " + request.target()).toList(),
					"the requests to the proxy");
			String expected = TestProxy.basicAuthorization(PROXY_USERNAME, proxyPassword);
			requests.forEach(request -> assertEquals(expected, request.proxyAuthorization(),
					"the header Proxy-Authorization of " + request));
		}
	}

	@Test
	void runSendsNoStepAndUsesTheKeptValueWhenTheKeptValuesGiveTheValueOfTheStepItemWithALifetime() {
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("accessToken", "Kept-" + UUID.randomUUID()));

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Requested(null, null, 200)), sentRequestsOf(outcome));
		assertEquals(List.of("GET " + STATUS_PATH), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals("Bearer " + keptValues.valid.get("accessToken"),
				headerAt(STATUS_PATH, "Authorization"), "the header Authorization of the operation"),
				() -> assertEquals(List.of(Set.of("accessToken")), keptValues.asked, "the items that the run asked for"),
				() -> assertEquals(Map.of(), keptValues.kept, "the values that the run gave to the kept values"));
	}

	@Test
	void runGivesTheValueAndTheLifetimeOfTheInvokerToTheKeptValuesWhenTheStepGivesAValueToAStepItemWithALifetime() {
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertAll(() -> assertEquals(Map.of("accessToken", token), keptValues.kept, "the values given to be kept"),
				() -> assertEquals(Map.of("accessToken", 3600), keptValues.lifetimes, "the lifetimes in seconds"));
	}

	/** The lifetime is the step reference {@code {#login.body.$.expires_in}}, and the response gives the number. */
	@Test
	void runGivesTheLifetimeOfTheResponseToTheKeptValuesWhenTheLifetimeIsAStepReference() {
		answerJson(TOKEN_PATH, 200, tokenBody("\"" + token + "\"", "120"));
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());

		run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), "{#login.body.$.expires_in}"), connector(), keptValues);

		assertAll(() -> assertEquals(Map.of("accessToken", token), keptValues.kept, "the values given to be kept"),
				() -> assertEquals(Map.of("accessToken", 120), keptValues.lifetimes, "the lifetimes in seconds"));
	}

	/** The step succeeds, the operation gets the value, and the kept values get nothing. */
	@ParameterizedTest(name = "expires_in {0}")
	@MethodSource("bodiesWithoutALifetime")
	void runGivesNothingToTheKeptValuesAndFailsNoStepWhenTheResponseGivesNoWholeNumberAtThePathOfTheLifetime(
			String form, String expiresIn) {
		answerJson(TOKEN_PATH, 200, tokenBody("\"" + token + "\"", expiresIn));
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), "{#login.body.$.expires_in}"), connector(), keptValues);

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertAll(() -> assertEquals("Bearer " + token, headerAt(STATUS_PATH, "Authorization"),
				"the header Authorization of the operation"),
				() -> assertEquals(Map.of(), keptValues.kept, "the values given to be kept"));
	}

	/** Each argument: a description, and the JSON text of {@code expires_in}, or {@code null} without the field. */
	static Stream<Arguments> bodiesWithoutALifetime() {
		return Stream.of(arguments("0", "0"), arguments("-1", "-1"), arguments("2147483648", "2147483648"),
				arguments("1.5", "1.5"), arguments("a text", "\"soon\""), arguments("null", "null"),
				arguments("not in the body", null));
	}

	@Test
	void runAsksTheKeptValuesForNoItemAndGivesNothingWhenNoStepItemHasALifetime() {
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("accessToken", "Kept-" + UUID.randomUUID()));

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()), configOf(List.of(login())),
				connector(), keptValues);

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, null, 200)),
				sentRequestsOf(outcome));
		assertAll(() -> assertEquals("Bearer " + token, headerAt(STATUS_PATH, "Authorization"),
				"the header Authorization of the operation"),
				() -> assertEquals(List.of(), keptValues.asked, "the items that the run asked for"),
				() -> assertEquals(Map.of(), keptValues.kept, "the values given to be kept"));
	}

	@Test
	void runGivesNothingToTheKeptValuesWhenTheStepFails() {
		answerJson(TOKEN_PATH, 200, "{\"error\": \"denied\", \"access_token\": \"" + token + "\"}");
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Requested("login", Reason.ERROR_CONDITION, 200)),
				sentRequestsOf(outcome));
		assertEquals(Map.of(), keptValues.kept, "the values given to be kept");
	}

	/** The step {@code login} is sent to the new address, so the run asks for no kept value and sends no request. */
	@Test
	void runAsksNoKeptValueAndSendsNoRequestWhenANeededRequestHasANewAddress() {
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login(localhostUrl() + TOKEN_PATH)),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertInstanceOf(RunOutcome.NewAddress.class, outcome);
		assertAll(() -> assertEquals(List.of(), requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals(List.of(), keptValues.asked, "the items that the run asked for"),
				() -> assertEquals(0, protectedValues.calls(), "the reads of the protected values"));
	}

	/**
	 * The step {@code session} gives {@code sessionId}, which has a lifetime, and the URL of the step {@code exchange}
	 * has it in the user information: the address of that URL is accepted before the step. The value moves the host, so
	 * the run sends no request of {@code exchange}, gives no outcome of the test, and drops the value.
	 */
	@Test
	void runDropsTheValuesAndGivesNoAddressWhenAStepValueMovesTheAddressOfALaterStep() {
		answerJson(LOGIN_PATH, 200, "{\"session\": \"localhost:" + externalSystem.port() + "/moved?\"}");
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());
		Operation exchange = new Operation("exchange", null, null, new Request("POST",
				"http://{sessionId}@127.0.0.1:" + externalSystem.port() + TOKEN_PATH, List.of(), List.of(), null), null,
				OK);
		List<Operation> steps = List.of(exchange, session());

		RunOutcome outcome = run.run(getStatus("Bearer {exchangedToken}"), steps,
				configWithLifetime(steps, "sessionId", 3600), connector(), keptValues);

		assertEquals(new RunOutcome.NoAddress(), outcome);
		assertAll(() -> assertEquals(List.of("POST " + LOGIN_PATH), requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals(Map.of("sessionId", "localhost:" + externalSystem.port() + "/moved?"),
						keptValues.given, "the values that the step gave"),
				() -> assertTrue(keptValues.dropped, "the values are dropped"),
				() -> assertEquals(Map.of(), keptValues.kept, "the values that stay"),
				() -> assertEquals(0, keptValues.ends, "the calls to end the values"));
	}

	/** The step values stay when a step fails: the failed step is the outcome of the run. */
	@Test
	void runDropsNothingWhenALaterStepFails() {
		answerJson(LOGIN_PATH, 200, "{\"session\": \"Session-" + UUID.randomUUID() + "\"}");
		answerJson(TOKEN_PATH, 401, "{}");
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());
		List<Operation> steps = List.of(exchange(), session());

		RunOutcome outcome = run.run(getStatus("Bearer {exchangedToken}"), steps,
				configWithLifetime(steps, "sessionId", 3600), connector(), keptValues);

		assertEquals(List.of(new Requested("session", null, 200),
				new Requested("exchange", Reason.STATUS_CODE, 401)), sentRequestsOf(outcome));
		assertAll(() -> assertFalse(keptValues.dropped, "the values are dropped"),
				() -> assertEquals(Set.of("sessionId"), keptValues.kept.keySet(), "the values that stay"),
				() -> assertEquals(0, keptValues.ends, "the calls to end the values"));
	}

	/**
	 * The step item is in the user information of the URL of the operation, as in the test of the address that a step
	 * value moves. The steps kept the value, and the operation has no address, so the run ends that value.
	 */
	@Test
	void runEndsTheKeptValuesAndGivesNoAddressWhenAStepValueMovesTheAddressOfTheOperationUrl() {
		answerJson(TOKEN_PATH, 200, tokenBody("\"localhost:" + externalSystem.port() + "/moved?\""));
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());
		Operation operation = new Operation("getStatus", "Get the status", null,
				new Request("GET", "http://{accessToken}@127.0.0.1:" + externalSystem.port() + STATUS_PATH, List.of(),
						List.of(), null),
				null, OK);

		RunOutcome outcome = run.run(operation, List.of(login()), configWithLifetime(List.of(login()), 3600),
				connector(), keptValues);

		assertEquals(new RunOutcome.NoAddress(), outcome);
		assertAll(() -> assertEquals(List.of("POST " + TOKEN_PATH), requestsAtTheExternalSystem(), "the requests"),
				() -> assertFalse(keptValues.dropped, "the values are dropped"),
				() -> assertEquals(1, keptValues.ends, "the calls to end the values"));
	}

	/** The token has a line break, so the operation does not go out, and the run ends the kept token. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("authorizationsWithTheStepItem")
	void runListsTheOperationWithIncorrectValueAndEndsTheKeptValuesWhenATokenWithALineBreakGoesIntoItsHeader(
			String form, String authorization) {
		answerJson(TOKEN_PATH, 200, tokenBody("\"Token-1\\r\\nX-Injected: 1\""));
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());

		RunOutcome outcome = run.run(getStatus(authorization), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Listed("login", false, null, 200),
				new Listed(null, false, Reason.INCORRECT_VALUE, null)), listOf(outcome));
		SentRequest operation = requestsOf(outcome).getLast();
		assertAll(() -> assertEquals(List.of("POST " + TOKEN_PATH), requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals("getStatus", operation.operationId(), "the ID of the operation"),
				() -> assertEquals("Get the status", operation.name(), "the name of the operation"),
				() -> assertNull(operation.durationMs(), "the duration of the operation"),
				() -> assertEquals(List.of("url"), operation.facts().items(), "the items of the operation"),
				() -> assertEquals(List.of("body.$.access_token"), operation.facts().paths(),
						"the paths of the step references of the operation"),
				() -> assertEquals(1, keptValues.ends, "the calls to end the values"));
	}

	/**
	 * The session of the step {@code session} has a line break and goes into a header of the step {@code exchange}. The
	 * step {@code exchange} does not go out, so the operation does not go out either.
	 */
	@Test
	void runListsTheStepWithIncorrectValueAndDropsTheValuesWhenAValueOfAnotherStepWithALineBreakGoesIntoItsHeader() {
		answerJson(LOGIN_PATH, 200, "{\"session\": \"Session-1\\nX-Injected: 1\"}");
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());
		List<Operation> steps = List.of(exchange(), session());

		RunOutcome outcome = run.run(getStatus("Bearer {exchangedToken}"), steps,
				configWithLifetime(steps, "sessionId", 3600), connector(), keptValues);

		assertEquals(List.of(new Listed("session", false, null, 200),
				new Listed("exchange", false, Reason.INCORRECT_VALUE, null)), listOf(outcome));
		SentRequest exchange = requestsOf(outcome).getLast();
		assertAll(() -> assertEquals(List.of("POST " + LOGIN_PATH), requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals("exchange", exchange.operationId(), "the ID of the step"),
				() -> assertEquals(List.of("body.$.session"), exchange.facts().paths(),
						"the paths of the step references of the step"),
				() -> assertTrue(keptValues.dropped, "the values are dropped"),
				() -> assertEquals(Map.of(), keptValues.kept, "the values that stay"));
	}

	/** The protected value {@code clientSecret} has a line break and goes into a header of the step {@code login}. */
	@Test
	void runListsOnlyTheStepWithIncorrectValueAndSendsNothingWhenAConnectorValueWithALineBreakGoesIntoItsHeader() {
		answerTheToken();
		answerTheStatus();
		ConnectorParts connector = new ConnectorParts(publicValues(), accepted(),
				() -> Map.of("clientSecret", clientSecret + "\n"), LIMITS, Optional::empty);

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector);

		SentRequest step = onlyRequestOf(outcome);
		assertAll(() -> assertEquals(List.of(), requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals("login", step.stepId(), "the step ID"),
				() -> assertEquals(Reason.INCORRECT_VALUE, step.reason(), "the reason"),
				() -> assertNull(step.statusCode(), "the status code"),
				() -> assertNull(step.durationMs(), "the duration"),
				() -> assertEquals(List.of("url", "clientSecret"), step.facts().items(), "the items"),
				() -> assertEquals(List.of(), step.facts().paths(), "the paths"));
	}

	/**
	 * The kept session has a line break and goes into a header of the step {@code exchange}. The run sends nothing, lists
	 * the kept step before the step that it did not send, and ends the kept session, so the next run gets a new one.
	 */
	@Test
	void runListsTheKeptStepAndEndsTheKeptValuesWhenAKeptValueWithALineBreakGoesIntoTheHeaderOfAStep() {
		answerJson(LOGIN_PATH, 200, "{\"session\": \"Session-" + UUID.randomUUID() + "\"}");
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("sessionId", "Kept-1\nX-Injected: 1"));
		List<Operation> steps = List.of(exchange(), session());

		RunOutcome outcome = run.run(getStatus("Bearer {exchangedToken}"), steps,
				configWithLifetime(steps, "sessionId", 3600), connector(), keptValues);

		assertEquals(List.of(new Listed("session", true, null, null),
				new Listed("exchange", false, Reason.INCORRECT_VALUE, null)), listOf(outcome));
		assertAll(() -> assertEquals(List.of(), requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals(1, keptValues.ends, "the calls to end the values"));
	}

	/**
	 * The step {@code exchange} needs the token of the sent step {@code login}, which has a line break, and the session of
	 * the kept step {@code session}, which comes after {@code login} in the order of the run.
	 */
	@Test
	void runListsTheKeptStepBetweenTheSentStepAndTheStepWithIncorrectValueWhenTheKeptStepFollowsTheSentOne() {
		answerJson(TOKEN_PATH, 200, tokenBody("\"Token-1\\nX-Injected: 1\""));
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("sessionId", "Kept-" + UUID.randomUUID()));
		Operation exchange = new Operation("exchange", null, null,
				new Request("POST", "{url}" + ADMIN_TOKEN_PATH, List.of(),
						List.of(new Header("X-Token", null, "{accessToken}"), new Header("X-Session", null, "{sessionId}")),
						null),
				null, OK);
		List<Operation> steps = List.of(login(), session(), exchange);

		RunOutcome outcome = run.run(getStatus("Bearer {exchangedToken}"), steps,
				configWithLifetime(steps, "sessionId", 3600), connector(), keptValues);

		assertEquals(List.of(new Listed("login", false, null, 200), new Listed("session", true, null, null),
				new Listed("exchange", false, Reason.INCORRECT_VALUE, null)), listOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH), requestsAtTheExternalSystem(), "the requests");
	}

	/**
	 * The external system refuses the kept token with 401, and the step then gives a token with a line break. The outcome
	 * lists the first attempt and then the repeat, whose operation does not go out.
	 */
	@Test
	void runListsBothAttemptsWhenTheRepeatAfterA401GetsATokenWithALineBreak() {
		String keptToken = "Kept-" + UUID.randomUUID();
		answerJson(TOKEN_PATH, 200, tokenBody("\"Token-1\\nX-Injected: 1\""));
		answerTheStatus();
		refuseTheStatusWith401For("Bearer " + keptToken);
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("accessToken", keptToken));

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Listed("login", true, null, null), new Listed(null, false, Reason.STATUS_CODE, 401),
				new Listed("login", false, null, 200), new Listed(null, false, Reason.INCORRECT_VALUE, null)),
				listOf(outcome));
		assertAll(
				() -> assertEquals(List.of("GET " + STATUS_PATH, "POST " + TOKEN_PATH), requestsAtTheExternalSystem(),
						"the requests"),
				() -> assertEquals(Map.of(), keptValues.kept, "the values that stay"));
	}

	/** The operation has an outcome, also a failed one, so the values stay. */
	@ParameterizedTest(name = "the status code {0}")
	@MethodSource("statusCodesOfTheOperation")
	void runEndsNoValueWhenTheOperationHasAnOutcome(int statusCode) {
		answerTheToken();
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)));
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());

		run.run(getStatus("Bearer {accessToken}"), List.of(login()), configWithLifetime(List.of(login()), 3600),
				connector(), keptValues);

		assertAll(() -> assertEquals(Map.of("accessToken", token), keptValues.kept, "the values that stay"),
				() -> assertEquals(0, keptValues.ends, "the calls to end the values"));
	}

	static Stream<Arguments> statusCodesOfTheOperation() {
		return Stream.of(arguments(200), arguments(401), arguments(500));
	}

	/**
	 * The external system refuses the kept token with 401 and accepts the token of the step. The run ends the kept
	 * values, sends the step that the kept value made unnecessary, and sends the operation again with the new token.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("authorizationsWithTheStepItem")
	void runEndsTheKeptValuesAndSendsTheStepAndTheOperationAgainWhenTheOperationGets401WithAKeptValue(String form,
			String authorization) {
		String keptToken = "Kept-" + UUID.randomUUID();
		answerTheToken();
		answerTheStatus();
		refuseTheStatusWith401For("Bearer " + keptToken);
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("accessToken", keptToken));

		RunOutcome outcome = run.run(getStatus(authorization), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Requested(null, Reason.STATUS_CODE, 401),
				new Requested("login", null, 200), new Requested(null, null, 200)), sentRequestsOf(outcome));
		assertAll(
				() -> assertEquals(List.of("GET " + STATUS_PATH, "POST " + TOKEN_PATH, "GET " + STATUS_PATH),
						requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals(List.of("Bearer " + keptToken, "Bearer " + token),
						headersAt(STATUS_PATH, "Authorization"), "the header Authorization of the 2 operation requests"),
				() -> assertEquals(1, keptValues.ends, "the calls to end the values"),
				() -> assertEquals(Map.of("accessToken", token), keptValues.kept, "the values that stay"));
	}

	/** Each argument: a description, and the header {@code Authorization} of the operation. */
	static Stream<Arguments> authorizationsWithTheStepItem() {
		return Stream.of(arguments("the operation names the step item", "Bearer {accessToken}"),
				arguments("the operation names the step item through a computed item", "{bearer}"));
	}

	/**
	 * The step {@code exchange} sends the kept value of {@code sessionId}, which has a lifetime, and the external system
	 * refuses it with 401. The run ends the kept values, sends the step {@code session} that the kept value made
	 * unnecessary, then {@code exchange} with the new session, and then the operation.
	 */
	@Test
	void runEndsTheKeptValuesAndSendsTheStepsAgainWhenAStepGets401WithAKeptValue() {
		String keptSession = "Kept-" + UUID.randomUUID();
		String newSession = "Session-" + UUID.randomUUID();
		answerJson(LOGIN_PATH, 200, "{\"session\": \"" + newSession + "\"}");
		answerTheToken();
		externalSystem.stubFor(post(urlPathEqualTo(TOKEN_PATH)).withHeader("X-Session", equalTo(keptSession))
			.willReturn(aResponse().withStatus(401)));
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("sessionId", keptSession));
		List<Operation> steps = List.of(exchange(), session());

		RunOutcome outcome = run.run(getStatus("Bearer {exchangedToken}"), steps,
				configWithLifetime(steps, "sessionId", 3600), connector(), keptValues);

		assertEquals(List.of(new Requested("exchange", Reason.STATUS_CODE, 401),
				new Requested("session", null, 200), new Requested("exchange", null, 200),
				new Requested(null, null, 200)), sentRequestsOf(outcome));
		assertAll(
				() -> assertEquals(List.of("POST " + TOKEN_PATH, "POST " + LOGIN_PATH, "POST " + TOKEN_PATH,
						"GET " + STATUS_PATH), requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals(List.of(keptSession, newSession), headersAt(TOKEN_PATH, "X-Session"),
						"the header X-Session of the 2 requests of the step exchange"),
				() -> assertEquals(List.of("Bearer " + token), headersAt(STATUS_PATH, "Authorization"),
						"the header Authorization of the operation"),
				() -> assertEquals(1, keptValues.ends, "the calls to end the values"));
	}

	/** The external system refuses each token with 401, also the token of the step that the repeat sends. */
	@Test
	void runSendsTheOperationNoThirdTimeWhenTheRepeatWithTheTokenOfTheStepGets401Again() {
		String keptToken = "Kept-" + UUID.randomUUID();
		answerTheToken();
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(401)));
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("accessToken", keptToken));

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Requested(null, Reason.STATUS_CODE, 401),
				new Requested("login", null, 200), new Requested(null, Reason.STATUS_CODE, 401)), sentRequestsOf(outcome));
		assertAll(
				() -> assertEquals(List.of("GET " + STATUS_PATH, "POST " + TOKEN_PATH, "GET " + STATUS_PATH),
						requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals(1, keptValues.ends, "the calls to end the values"));
	}

	/**
	 * After the end, the kept values give a kept token again, as when another test kept it in the meantime, and the
	 * external system refuses it with 401 again. The run repeats 1 time for each run, so it sends the operation no third
	 * time.
	 */
	@Test
	void runSendsTheOperationNoThirdTimeWhenTheRepeatGets401AgainWithAKeptValue() {
		String keptToken = "Kept-" + UUID.randomUUID();
		answerTheToken();
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(401)));
		FakeKeptValues keptValues = FakeKeptValues.withValuesOfAnotherTest(Map.of("accessToken", keptToken));

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Requested(null, Reason.STATUS_CODE, 401),
				new Requested(null, Reason.STATUS_CODE, 401)), sentRequestsOf(outcome));
		assertEquals(List.of("GET " + STATUS_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem(),
				"the requests");
	}

	/** From the second try on, the page has a token from before the try, so 401 can refuse it. */
	@Test
	void runSendsTheStepsAgainAfter401Only1TimeWhen2TriesOfTheSamePageGetIt() {
		answerTheToken();
		PageRequest request = new PageRequest(Answer.OTHER, Answer.UNAUTHORIZED, Answer.OTHER, Answer.UNAUTHORIZED,
				Answer.OTHER);
		PageStepValues ofThePage = new PageStepValues();

		List<RunEnd<Integer>> tries = List.of(tryOf(request, ofThePage), tryOf(request, ofThePage),
				tryOf(request, ofThePage));

		assertEquals(List.of(1, 3, 4), tries.stream().map(AuthenticationRunTest::lastRequestOf).toList(),
				"the last request of each try");
		assertEquals(List.of("POST " + TOKEN_PATH, "POST " + TOKEN_PATH), requestsAtTheExternalSystem());
	}

	@Test
	void runSendsTheStepsAgainAfter401ForTheNextPageWhenTheEarlierPageGotItToo() {
		answerTheToken();
		PageRequest request = new PageRequest(Answer.OTHER, Answer.UNAUTHORIZED, Answer.OTHER, Answer.UNAUTHORIZED,
				Answer.OTHER);
		PageStepValues ofThePages = new PageStepValues();
		tryOf(request, ofThePages);
		tryOf(request, ofThePages);

		ofThePages.nextPage();
		RunEnd<Integer> ofTheNextPage = tryOf(request, ofThePages);

		assertEquals(5, lastRequestOf(ofTheNextPage));
		assertEquals(List.of("POST " + TOKEN_PATH, "POST " + TOKEN_PATH, "POST " + TOKEN_PATH),
				requestsAtTheExternalSystem());
	}

	private RunEnd<Integer> tryOf(PageRequest request, PageStepValues shared) {
		List<Operation> steps = List.of(login());
		RunStop stop = new RunStop();
		return run.run(request, connector().with(configOf(steps), steps), KeptValues.none(), shared, stop,
				new FakeTurn(stop));
	}

	private static int lastRequestOf(RunEnd<Integer> end) {
		return assertInstanceOf(RunEnd.Last.class, end).result() instanceof Integer number ? number : 0;
	}

	/** The status code 403 is no reason to send the steps again: the run sends no request after it. */
	@Test
	void runEndsNoValueAndSendsNoRepeatWhenTheOperationGets403WithAKeptValue() {
		String keptToken = "Kept-" + UUID.randomUUID();
		answerTheToken();
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(403)));
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("accessToken", keptToken));

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Requested(null, Reason.STATUS_CODE, 403)), sentRequestsOf(outcome));
		assertAll(() -> assertEquals(List.of("GET " + STATUS_PATH), requestsAtTheExternalSystem(), "the requests"),
				() -> assertEquals(0, keptValues.ends, "the calls to end the values"));
	}

	/** The operation used the token of the step of this run, not a kept value, so 401 gives no repeat. */
	@Test
	void runEndsNoValueAndSendsNoRepeatWhenTheOperationGets401WithTheValueOfAStepOfTheRun() {
		answerTheToken();
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(401)));
		FakeKeptValues keptValues = new FakeKeptValues(Map.of());

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Requested("login", null, 200), new Requested(null, Reason.STATUS_CODE, 401)),
				sentRequestsOf(outcome));
		assertAll(
				() -> assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem(),
						"the requests"),
				() -> assertEquals(0, keptValues.ends, "the calls to end the values"));
	}

	/**
	 * The operation names the step item {@code accessToken} of the step {@code login} and the step item
	 * {@code sessionId} of the step {@code session}, which has a lifetime and a valid kept value. No step needs the other,
	 * so the step references keep the order of the invoker list: {@code login}, then {@code session}. The run sends
	 * {@code login} and not {@code session}, and the outcome lists {@code session} as kept between {@code login} and
	 * the operation, without a reason, a status code and a duration.
	 */
	@Test
	void runListsTheKeptStepAtItsPlaceInTheOrderOfTheStepReferencesWhenAKeptValueMakesTheStepUnnecessary() {
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("sessionId", "Kept-" + UUID.randomUUID()));
		List<Operation> steps = List.of(login(), session());
		Operation operation = getStatusWithHeaders(new Header("Authorization", null, "Bearer {accessToken}"),
				new Header("X-Session", null, "{sessionId}"));

		RunOutcome outcome = run.run(operation, steps, configWithLifetime(steps, "sessionId", 3600), connector(),
				keptValues);

		assertEquals(List.of(new Listed("login", false, null, 200), new Listed("session", true, null, null),
				new Listed(null, false, null, 200)), listOf(outcome));
		assertEquals(List.of("POST " + TOKEN_PATH, "GET " + STATUS_PATH), requestsAtTheExternalSystem(),
				"the requests");
		SentRequest kept = requestsOf(outcome).get(1);
		assertAll(() -> assertEquals("session", kept.operationId(), "the ID of the operation of the kept step"),
				() -> assertNull(kept.durationMs(), "the duration of the kept step"));
	}

	/**
	 * The operation names the step item {@code exchangedToken} of the step {@code exchange}, which has a lifetime and a
	 * valid kept value. Only the request of {@code exchange} needs the step {@code session}, so {@code session} is no
	 * request of the run: the outcome lists {@code exchange} as kept and then the operation, and not {@code session}.
	 */
	@Test
	void runListsNoStepThatOnlyAKeptStepNeedsWhenAKeptValueMakesTheStepThatNeedsItUnnecessary() {
		answerJson(LOGIN_PATH, 200, "{\"session\": \"Session-" + UUID.randomUUID() + "\"}");
		answerTheToken();
		answerTheStatus();
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("exchangedToken", "Kept-" + UUID.randomUUID()));
		List<Operation> steps = List.of(exchange(), session());

		RunOutcome outcome = run.run(getStatus("Bearer {exchangedToken}"), steps,
				configWithLifetime(steps, "exchangedToken", 3600), connector(), keptValues);

		assertEquals(List.of(new Listed("exchange", true, null, null), new Listed(null, false, null, 200)),
				listOf(outcome));
		assertEquals(List.of("GET " + STATUS_PATH), requestsAtTheExternalSystem(), "the requests");
	}

	/**
	 * The token endpoint answers after {@value #STEP_DELAY_MILLIS} milliseconds, so the duration of the step is that
	 * time or more. The operation gets its answer at once, and its duration is a number too.
	 */
	@Test
	void runGivesTheTimeUntilTheFullResponseOfEachSentRequestWhenTheRequestsGetTheirResponses() {
		externalSystem.stubFor(post(urlPathEqualTo(TOKEN_PATH))
			.willReturn(json(200, tokenBody("\"" + token + "\"")).withFixedDelay(STEP_DELAY_MILLIS)));
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector());

		List<SentRequest> requests = requestsOf(outcome);
		assertEquals(2, requests.size(), "the requests of the run");
		assertAll(() -> assertDurationOfAtLeast(STEP_DELAY_MILLIS, requests.get(0), "the step"),
				() -> assertDurationOfAtLeast(0, requests.get(1), "the operation"));
	}

	/**
	 * The step {@code login} without a name gets no response at all: the outcome has no duration and no name, and the
	 * host for the message of the reason.
	 */
	@Test
	void runGivesTheHostAndNoDurationAndNoNameWhenTheStepWithoutANameGetsNoResponse() {
		externalSystem.stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector());

		SentRequest step = onlyRequestOf(outcome);
		assertAll(() -> assertEquals(Reason.NO_CONNECTION, step.reason(), "the reason"),
				() -> assertEquals("127.0.0.1", step.facts().host(), "the host"),
				() -> assertNull(step.durationMs(), "the duration"),
				() -> assertNull(step.name(), "the name of a step without a name"));
	}

	/** The step has the name {@value #LOGIN_NAME}, and the operation has the name {@code Get the status}. */
	@Test
	void runGivesTheNamesAndNoFactsWhenEachRequestSucceeds() {
		answerTheToken();
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login("{url}" + TOKEN_PATH, LOGIN_NAME)),
				connector());

		List<SentRequest> requests = requestsOf(outcome);
		assertEquals(2, requests.size(), "the requests of the run");
		SentRequest step = requests.get(0);
		SentRequest ofTheOperation = requests.get(1);
		assertAll(() -> assertEquals("login", step.stepId(), "the step ID of the step"),
				() -> assertEquals("login", step.operationId(), "the ID of the operation of the step"),
				() -> assertEquals(LOGIN_NAME, step.name(), "the name of the step"),
				() -> assertFalse(step.kept(), "the step is kept"),
				() -> assertEquals(RequestFacts.NONE, step.facts(), "the facts of the step"),
				() -> assertNull(ofTheOperation.stepId(), "the step ID of the operation"),
				() -> assertEquals("getStatus", ofTheOperation.operationId(), "the ID of the operation"),
				() -> assertEquals("Get the status", ofTheOperation.name(), "the name of the operation"),
				() -> assertEquals(RequestFacts.NONE, ofTheOperation.facts(), "the facts of the operation"));
	}

	/**
	 * The operation is <code>GET {url}/status</code> with the header <code>Authorization: Bearer {accessToken}</code>, a
	 * step item, and the header <code>X-Api-Key: {apiKeyHeader}</code>, a computed item with the text
	 * <code>Key {clientSecret}</code>. It gets the status code 500. Its items are its public and protected items, also
	 * through a computed item, and not the step item or the computed item themselves.
	 */
	@Test
	void runGivesTheHostAndTheItemsOfTheOperationWhenItFailsAndNamesAProtectedItemThroughAComputedItem() {
		answerTheToken();
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(500)));
		List<Operation> steps = List.of(login());
		List<ConfigItem> config = new ArrayList<>(configOf(steps));
		config.add(computed("apiKeyHeader", "Key {clientSecret}"));
		Operation operation = getStatusWithHeaders(new Header("Authorization", null, "Bearer {accessToken}"),
				new Header("X-Api-Key", null, "{apiKeyHeader}"));

		RunOutcome outcome = run.run(operation, steps, config, connector());

		SentRequest ofTheOperation = requestsOf(outcome).getLast();
		assertAll(() -> assertEquals(Reason.STATUS_CODE, ofTheOperation.reason(), "the reason"),
				() -> assertEquals("127.0.0.1", ofTheOperation.facts().host(), "the host"),
				() -> assertEquals(List.of("url", "clientSecret"), ofTheOperation.facts().items(), "the items"));
	}

	/**
	 * The step {@code session} succeeds, and then the step {@code exchange}, which names the public item {@code url} and
	 * the value of the first step, fails. The message about the failed step names its parts, and there is no message
	 * about the successful one.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("messagesOfAFailedStep")
	void runGivesTheMessageOnlyOfTheFailedStepWhenTheStepBeforeItSucceeds(Reason reason, String session,
			ResponseDefinitionBuilder answer, String expected) {
		answerJson(LOGIN_PATH, 200, "{\"session\": \"" + session + "\"}");
		externalSystem.stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(answer));
		Operation exchange = new Operation("exchange", null, null, exchange().request(), null, ERROR_EXISTS);

		RunOutcome outcome = runOf(getStatus("Bearer {exchangedToken}"), List.of(session(), exchange), connector());

		List<SentRequest> requests = requestsOf(outcome);
		assertEquals(2, requests.size(), "the requests of the run");
		assertAll(() -> assertEquals(reason, requests.get(1).reason(), "the reason of the failed step"),
				() -> assertNull(RequestMessages.of(requests.get(0), 10), "the message of the successful step"),
				() -> assertEquals(expected, RequestMessages.of(requests.get(1), 10), "the message of the failed step"));
	}

	/** Each argument: the reason, the value of the first step, the answer to the second step, and its message. */
	static Stream<Arguments> messagesOfAFailedStep() {
		return Stream.of(
				arguments(Reason.STATUS_CODE, "blue", json(500, "{}"),
						"The request exchange got the status code 500. Examine the values of url."),
				arguments(Reason.ERROR_CONDITION, "blue", json(200, "{\"error\": \"locked\"}"),
						"An error condition of the request exchange applies at body.$.error. Examine the values of url."),
				arguments(Reason.NO_VALUE, "blue", json(200, "{}"),
						"The response to the request exchange has no value at body.$.access_token. Examine the values of"
								+ " url."),
				arguments(Reason.NO_CONNECTION, "blue", aResponse().withFault(Fault.EMPTY_RESPONSE),
						"The request exchange cannot connect to the host 127.0.0.1. Examine the host name and the"
								+ " network."),
				arguments(Reason.INCORRECT_VALUE, "blue\\ngreen", json(200, "{}"),
						"The request exchange was not sent, because a value has a character that a header cannot have, or"
								+ " is above a limit. Examine the values of url, and the values that the authentication"
								+ " steps give at body.$.session."));
	}

	/** The response of the step has no field {@code access_token}, which the operation needs. */
	@Test
	void runGivesThePathOfTheStepReferenceAndTheItemsWhenTheResponseOfTheStepHasNoValueAtIt() {
		answerJson(TOKEN_PATH, 200, "{\"token_type\": \"Bearer\"}");
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector());

		SentRequest step = onlyRequestOf(outcome);
		assertAll(() -> assertEquals(Reason.NO_VALUE, step.reason(), "the reason"),
				() -> assertEquals(List.of("body.$.access_token"), step.facts().paths(), "the paths"),
				() -> assertEquals(List.of("url", "clientSecret"), step.facts().items(), "the items"));
	}

	/** The response 200 of the step {@code login} is an error when its body has the field {@code error}. */
	@Test
	void runGivesThePathOfTheErrorConditionAndTheItemsWhenAnErrorConditionOfTheStepApplies() {
		answerJson(TOKEN_PATH, 200, "{\"error\": \"locked\", " + tokenBody("\"T-1\"").substring(1));
		answerTheStatus();

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()), connector());

		SentRequest step = onlyRequestOf(outcome);
		assertAll(() -> assertEquals(Reason.ERROR_CONDITION, step.reason(), "the reason"),
				() -> assertEquals(List.of("body.$.error"), step.facts().paths(), "the paths"),
				() -> assertEquals(List.of("url", "clientSecret"), step.facts().items(), "the items"));
	}

	/**
	 * The external system refuses the kept token with 401 and accepts the token of the step. The outcome lists the first
	 * attempt, the kept step and the refused operation, and then the repeat, the sent step and the operation.
	 */
	@Test
	void runListsTheKeptStepAndTheRefusedOperationBeforeTheRepeatWhenTheOperationGets401WithAKeptValue() {
		String keptToken = "Kept-" + UUID.randomUUID();
		answerTheToken();
		answerTheStatus();
		refuseTheStatusWith401For("Bearer " + keptToken);
		FakeKeptValues keptValues = new FakeKeptValues(Map.of("accessToken", keptToken));

		RunOutcome outcome = run.run(getStatus("Bearer {accessToken}"), List.of(login()),
				configWithLifetime(List.of(login()), 3600), connector(), keptValues);

		assertEquals(List.of(new Listed("login", true, null, null), new Listed(null, false, Reason.STATUS_CODE, 401),
				new Listed("login", false, null, 200), new Listed(null, false, null, 200)), listOf(outcome));
	}

	/** Each value has 6,000,000 characters, so the values of 1 step are in the limit and those of 2 steps are not. */
	@Test
	void runEndsAtTheStepWithNoValueAndKeepsNoValueOfItWhenTheValuesOfTheStepsAreAboveTheLimitTogether() {
		String part = "\"" + "x".repeat(1_000_000) + "\"";
		answerJson(TOKEN_PATH, 200, "{\"part\": " + part + "}");
		answerJson(LOGIN_PATH, 200, "{\"part\": " + part + "}");
		String joined = ".body.$.concat($.part,$.part,$.part,$.part,$.part,$.part)}";
		List<ConfigItem> config = List.of(item("url", "public"), item("clientSecret", "protected"),
				stepItem("accessToken", "{#login" + joined),
				new ConfigItem("sessionId", "private", null, null, 3600, "{#session" + joined));
		FakeKeptValues kept = new FakeKeptValues(Map.of());

		RunOutcome outcome = run.run(
				getStatusWithHeaders(new Header("X-Token", null, "{accessToken}"),
						new Header("X-Session", null, "{sessionId}")),
				List.of(login(), session()), config, connector(), kept);

		assertAll(
				() -> assertEquals(
						List.of(new Requested("login", null, 200), new Requested("session", Reason.NO_VALUE, 200)),
						sentRequestsOf(outcome)),
				() -> assertEquals(List.of("POST " + TOKEN_PATH, "POST " + LOGIN_PATH), requestsAtTheExternalSystem()),
				() -> assertEquals(Map.of(), kept.given));
	}

	/**
	 * The kept value and the new value have 10,485,760 characters together, or 1 more. The URL of the operation has no
	 * placeholder, because its value would count for the limit of 1 request, which is the same number.
	 */
	@ParameterizedTest(name = "a new value of {0} characters")
	@ValueSource(ints = { 5, 6 })
	void runCountsAKeptValueForTheLimitOf10485760Characters(int length) {
		answerJson(LOGIN_PATH, 200, "{\"session\": \"" + "s".repeat(length) + "\"}");
		externalSystem.stubFor(post(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
		List<Operation> steps = List.of(login(), session());
		Operation operation = new Operation("getStatus", null, null,
				new Request("POST", externalSystemUrl() + STATUS_PATH, List.of(),
						List.of(new Header("X-Session", null, "{sessionId}")),
						new Body("application/json", "object", null,
								List.of(new Field("token", null, "string", null, false, null, null, null, "{accessToken}")), null)),
				null, OK);

		RunOutcome outcome = run.run(operation, steps, configWithLifetime(steps, 3600), connector(),
				new FakeKeptValues(Map.of("accessToken", "k".repeat(10_485_755))));

		assertEquals(length == 5
				? List.of(new Listed("login", true, null, null), new Listed("session", false, null, 200),
						new Listed(null, false, null, 200))
				: List.of(new Listed("login", true, null, null), new Listed("session", false, Reason.NO_VALUE, 200)),
				listOf(outcome));
	}

	/**
	 * The kept value has 95 characters, and the limit of the connector is 100 characters for all step values. The URL of
	 * the operation has no placeholder, because its value would count for the limit of 1 request, which is the same number.
	 */
	@ParameterizedTest(name = "a new value of {0} characters")
	@ValueSource(ints = { 5, 6 })
	void runEndsAtTheStepWithNoValueWhenTheStepValuesHaveMoreCharactersThanTheLimitOfTheConnector(int length) {
		answerJson(LOGIN_PATH, 200, "{\"session\": \"" + "s".repeat(length) + "\"}");
		answerTheStatus();
		List<Operation> steps = List.of(login(), session());
		Operation operation = new Operation("getStatus", null, null,
				new Request("GET", externalSystemUrl() + STATUS_PATH, List.of(), List.of(
						new Header("X-Token", null, "{accessToken}"), new Header("X-Session", null, "{sessionId}")), null),
				null, OK);

		RunOutcome outcome = run.run(operation, steps, configWithLifetime(steps, 3600), connectorWith(new HeldSizes(1_000, 1_000, 100)),
				new FakeKeptValues(Map.of("accessToken", "k".repeat(95))));

		assertEquals(length == 5
				? List.of(new Listed("login", true, null, null), new Listed("session", false, null, 200),
						new Listed(null, false, null, 200))
				: List.of(new Listed("login", true, null, null), new Listed("session", false, Reason.NO_VALUE, 200)),
				listOf(outcome));
	}

	/**
	 * The step has less than 500 bytes with its header. The token of 400 characters makes the request of the operation
	 * larger than the limit of 700 bytes.
	 */
	@Test
	void runListsTheOperationWithIncorrectValueAndDoesNotSendItWhenItIsLargerThanTheLimitOfTheConnector() {
		answerJson(TOKEN_PATH, 200, tokenBody("\"" + "t".repeat(400) + "\""));

		RunOutcome outcome = runOf(getStatus("Bearer {accessToken}"), List.of(login()),
				connectorWith(new HeldSizes(700, 1_000, 1_000)));

		assertAll(
				() -> assertEquals(
						List.of(new Requested("login", null, 200), new Requested(null, Reason.INCORRECT_VALUE, null)),
						sentRequestsOf(outcome)),
				() -> assertEquals(List.of("POST " + TOKEN_PATH), requestsAtTheExternalSystem()));
	}

	/** The run of the operation and the steps, with the config of {@link #configOf(List)}. */
	private RunOutcome runOf(Operation operation, List<Operation> steps, ConnectorParts connector) {
		return run.run(operation, steps, configOf(steps), connector);
	}

	/**
	 * The requests of an outcome that must be {@link RunOutcome.Sent}, with only what the tests of the sent requests
	 * compare: each sent request with its step ID, its reason and its status code, without a kept step, and without the
	 * ID of the operation, the name, the duration and the facts.
	 */
	private static List<Requested> sentRequestsOf(RunOutcome outcome) {
		return requestsOf(outcome).stream()
			.filter(request -> !request.kept())
			.map(request -> new Requested(request.stepId(), request.reason(), request.statusCode()))
			.toList();
	}

	/** The requests of an outcome that must be {@link RunOutcome.Sent}, also each kept step, in their order. */
	private static List<SentRequest> requestsOf(RunOutcome outcome) {
		return assertInstanceOf(RunOutcome.Sent.class, outcome).requests();
	}

	/** The 1 request of an outcome that must be {@link RunOutcome.Sent} with 1 request. */
	private static SentRequest onlyRequestOf(RunOutcome outcome) {
		List<SentRequest> requests = requestsOf(outcome);
		assertEquals(1, requests.size(), "the requests of the run");
		return requests.get(0);
	}

	/**
	 * Each request of an outcome that must be {@link RunOutcome.Sent}, also each kept step, with its step ID, whether it
	 * is kept, its reason and its status code.
	 */
	private static List<Listed> listOf(RunOutcome outcome) {
		return requestsOf(outcome).stream()
			.map(request -> new Listed(request.stepId(), request.kept(), request.reason(), request.statusCode()))
			.toList();
	}

	/** The request has a duration of the number of milliseconds or more. */
	private static void assertDurationOfAtLeast(long millis, SentRequest request, String description) {
		assertNotNull(request.durationMs(), "the duration of " + description);
		assertTrue(request.durationMs() >= millis,
				"the duration of " + description + " is " + request.durationMs() + " ms, at least " + millis + " ms");
	}

	/**
	 * The items of the config of an invoker with the steps, as the check of an invoker accepts it: the public item
	 * {@code url}, the protected item {@code clientSecret}, the computed item {@code stepHost} with the host of the
	 * external system, and the step items of each step. Each step item names a step of the list.
	 * <ul>
	 * <li>{@code login}: {@code accessToken}, {@code tokenType} and {@code instanceHost}, and the computed item
	 * {@code bearer} (<code>Bearer {accessToken}</code>).</li>
	 * <li>{@code session}: {@code sessionId}.</li>
	 * <li>{@code exchange}: {@code exchangedToken}.</li>
	 * <li>{@code adminLogin}: {@code adminToken}.</li>
	 * </ul>
	 */
	private static List<ConfigItem> configOf(List<Operation> steps) {
		Map<String, List<ConfigItem>> itemsOfEachStep = Map.of(
				"login", List.of(stepItem("accessToken", "{#login.body.$.access_token}"),
						stepItem("tokenType", "{#login.body.$.token_type}"),
						stepItem("instanceHost", "{#login.body.$.host}"), computed("bearer", "Bearer {accessToken}")),
				"session", List.of(stepItem("sessionId", "{#session.body.$.session}")),
				"exchange", List.of(stepItem("exchangedToken", "{#exchange.body.$.access_token}")),
				"adminLogin", List.of(stepItem("adminToken", "{#adminLogin.body.$.access_token}")));
		List<ConfigItem> config = new ArrayList<>(
				List.of(item("url", "public"), item("clientSecret", "protected"), computed("stepHost", "127.0.0.1")));
		steps.forEach(step -> config.addAll(itemsOfEachStep.get(step.id())));
		return config;
	}

	/** The config of {@link #configOf(List)} with the lifetime on the step item {@code accessToken}. */
	private static List<ConfigItem> configWithLifetime(List<Operation> steps, Object lifetime) {
		return configWithLifetime(steps, "accessToken", lifetime);
	}

	/** The config of {@link #configOf(List)} with the lifetime on the step item. */
	private static List<ConfigItem> configWithLifetime(List<Operation> steps, String stepItem, Object lifetime) {
		return configOf(steps).stream()
			.map(item -> item.name().equals(stepItem)
					? new ConfigItem(stepItem, "private", null, null, lifetime, item.value()) : item)
			.toList();
	}

	/** The connector with the URL of the external system, its accepted address and no proxy. */
	private ConnectorParts connector() {
		return new ConnectorParts(publicValues(), accepted(), protectedValues, LIMITS, Optional::empty);
	}

	/** The connector of {@link #connector()} with other sizes in the memory. */
	private ConnectorParts connectorWith(HeldSizes held) {
		return new ConnectorParts(publicValues(), accepted(), protectedValues,
				new RequestLimits(LIMITS.timeout(), true, LIMITS.maxResponseBodyBytes(), held), Optional::empty);
	}

	private static Map<String, String> publicValues() {
		return Map.of("url", externalSystemUrl());
	}

	private static Set<String> accepted() {
		return Set.of(externalSystemUrl());
	}

	/** The step {@code login}: <code>POST {url}/oauth/token</code> with the secret of the client. */
	private static Operation login() {
		return login("{url}" + TOKEN_PATH);
	}

	/** The step {@code login} with the URL, with the header <code>X-Client-Secret: {clientSecret}</code>. */
	private static Operation login(String url) {
		return login(url, null);
	}

	/**
	 * The step {@code login} with the URL and the name, with the header <code>X-Client-Secret: {clientSecret}</code>.
	 *
	 * @param name the name of the step; {@code null} for a step without a name
	 */
	private static Operation login(String url, String name) {
		return new Operation("login", name, null,
				new Request("POST", url, List.of(), List.of(new Header("X-Client-Secret", null, "{clientSecret}")),
						null),
				null, ERROR_EXISTS);
	}

	/** The step {@code session}: <code>POST {url}/oauth/login</code> with the secret of the client. */
	private static Operation session() {
		return new Operation("session", null, null, new Request("POST", "{url}" + LOGIN_PATH, List.of(),
				List.of(new Header("X-Client-Secret", null, "{clientSecret}")), null), null, OK);
	}

	/** The step {@code exchange}: <code>POST {url}/oauth/token</code> with the session of the step {@code session}. */
	private static Operation exchange() {
		return new Operation("exchange", null, null, new Request("POST", "{url}" + TOKEN_PATH, List.of(),
				List.of(new Header("X-Session", null, "{sessionId}")), null), null, OK);
	}

	/** The step {@code adminLogin} with the URL and the secret of the client. */
	private static Operation adminLogin(String url) {
		return new Operation("adminLogin", null, null,
				new Request("POST", url, List.of(), List.of(new Header("X-Client-Secret", null, "{clientSecret}")),
						null),
				null, OK);
	}

	/** The operation {@code getStatus}: <code>GET {url}/status</code> with the header {@code Authorization}. */
	private static Operation getStatus(String authorization) {
		return getStatusWithHeaders(new Header("Authorization", null, authorization));
	}

	/** The operation {@code getStatus}: <code>GET {url}/status</code> with the headers. */
	private static Operation getStatusWithHeaders(Header... headers) {
		return new Operation("getStatus", "Get the status", null,
				new Request("GET", "{url}" + STATUS_PATH, List.of(), List.of(headers), null), null, OK);
	}

	/**
	 * The token endpoint answers with the token of the test, the token type {@code Bearer} and the host of the external
	 * system: a value for each step item of {@code login}.
	 */
	private void answerTheToken() {
		answerJson(TOKEN_PATH, 200, tokenBody("\"" + token + "\""));
	}

	/** The body of the token endpoint with the JSON value of the field {@code access_token}, and the other 2 fields. */
	private static String tokenBody(String accessToken) {
		return "{\"access_token\": " + accessToken + ", \"token_type\": \"Bearer\", \"host\": \"127.0.0.1\"}";
	}

	/** The body of the token endpoint with the field {@code expires_in}; a Java {@code null} gives no such field. */
	private static String tokenBody(String accessToken, String expiresIn) {
		String body = tokenBody(accessToken);
		return expiresIn == null ? body : body.substring(0, body.length() - 1) + ", \"expires_in\": " + expiresIn + "}";
	}

	/** The operation gets the status code 200 without a body. */
	private static void answerTheStatus() {
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
	}

	/** Each {@code POST} to the path gets the status code and the JSON body. */
	private static void answerJson(String path, int statusCode, String body) {
		externalSystem.stubFor(post(urlPathEqualTo(path)).willReturn(json(statusCode, body)));
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	/** The method and the path of each request at the external system, in the order of arrival. */
	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl())).stream()
			.map(request -> request.getMethod().getName() + " " + request.getUrl())
			.toList();
	}

	/** The operation gets the status code 401 when its header {@code Authorization} has the value. */
	private static void refuseTheStatusWith401For(String authorization) {
		externalSystem.stubFor(get(urlPathEqualTo(STATUS_PATH)).withHeader("Authorization", equalTo(authorization))
			.willReturn(aResponse().withStatus(401)));
	}

	/** The value of the header in each request to the path at the external system, in the order of arrival. */
	private static List<String> headersAt(String path, String name) {
		return externalSystem.findAll(anyRequestedFor(urlPathEqualTo(path))).stream()
			.map(request -> request.getHeader(name))
			.toList();
	}

	/** The value of the header in the 1 request to the path that the external system got. */
	private static String headerAt(String path, String name) {
		List<LoggedRequest> requests = externalSystem.findAll(anyRequestedFor(urlPathEqualTo(path)));
		assertEquals(1, requests.size(), "the requests to " + path);
		return requests.get(0).getHeader(name);
	}

	/** The URL of the external system without a path, {@code http://127.0.0.1:<port>}, which is also its address. */
	private static String externalSystemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	/** The URL of the same server with the host name {@code localhost}: another address. */
	private static String localhostUrl() {
		return "http://localhost:" + externalSystem.port();
	}

	private static ConfigItem item(String name, String access) {
		return new ConfigItem(name, access, null, null, null, null);
	}

	/** A computed item: a private item whose text gives its value. */
	private static ConfigItem computed(String name, String text) {
		return new ConfigItem(name, "private", null, null, null, text);
	}

	/** A step item: a private item whose text is 1 step reference, without a lifetime. */
	private static ConfigItem stepItem(String name, String stepReference) {
		return new ConfigItem(name, "private", null, null, null, stepReference);
	}

	/** The protected values of the connector, with the number of reads. */
	private final class RecordingValues implements Supplier<Map<String, String>> {

		private int calls;

		@Override
		public Map<String, String> get() {
			calls++;
			return Map.of("clientSecret", clientSecret);
		}

		int calls() {
			return calls;
		}

	}

	/**
	 * The kept values of a test: the valid values that it gives, the items that the run asked for, the values that the
	 * run gave and the lifetimes of them, whether the run dropped the values, and the number of calls to end them. A drop
	 * removes the values that the object holds, as an implementation does. An end removes the connector session, so the
	 * object then gives no valid value and holds no value, as an implementation does; the object of
	 * {@link #withValuesOfAnotherTest(Map)} gives the valid values again after an end, as when another test kept the same
	 * values in the meantime.
	 */
	private static final class FakeKeptValues implements KeptValues {

		private final Map<String, String> valid = new LinkedHashMap<>();

		/** {@code true} when an end removes the valid values. */
		private final boolean endRemovesTheValidValues;

		private final List<Set<String>> asked = new ArrayList<>();

		/** The values that the run gave to be kept and that the object still holds. */
		private final Map<String, String> kept = new LinkedHashMap<>();

		/** Each value that the run gave, also a value that a drop removed. */
		private final Map<String, String> given = new LinkedHashMap<>();

		private final Map<String, Integer> lifetimes = new LinkedHashMap<>();

		private boolean dropped;

		private int ends;

		FakeKeptValues(Map<String, String> valid) {
			this(valid, true);
		}

		private FakeKeptValues(Map<String, String> valid, boolean endRemovesTheValidValues) {
			this.valid.putAll(valid);
			this.endRemovesTheValidValues = endRemovesTheValidValues;
		}

		/** The kept values that give the valid values again after an end: another test kept them in the meantime. */
		static FakeKeptValues withValuesOfAnotherTest(Map<String, String> valid) {
			return new FakeKeptValues(valid, false);
		}

		@Override
		public <T> T use(Set<String> items, Send<T> send) {
			asked.add(items);
			Map<String, String> offered = new LinkedHashMap<>(valid);
			offered.keySet().retainAll(items);
			return send.send(offered, new Keep() {

				@Override
				public void value(String item, String value, int lifetimeSeconds) {
					given.put(item, value);
					lifetimes.put(item, lifetimeSeconds);
					if (!dropped) {
						kept.put(item, value);
					}
				}

				@Override
				public void drop() {
					dropped = true;
					kept.clear();
				}

			});
		}

		@Override
		public void end() {
			ends++;
			kept.clear();
			if (endRemovesTheValidValues) {
				valid.clear();
			}
		}

	}

	/**
	 * 1 sent request of an outcome as the tests of the sent requests compare it.
	 *
	 * @param stepId     the step ID; {@code null} for the request of the operation
	 * @param reason     the reason, or {@code null}
	 * @param statusCode the status code, or {@code null}
	 */
	private record Requested(String stepId, Reason reason, Integer statusCode) {

	}

	/**
	 * 1 request of an outcome as the tests of the order compare it.
	 *
	 * @param stepId     the step ID; {@code null} for the request of the operation
	 * @param kept       {@code true} for a step that a kept value made unnecessary
	 * @param reason     the reason, or {@code null}
	 * @param statusCode the status code, or {@code null}
	 */
	private record Listed(String stepId, boolean kept, Reason reason, Integer statusCode) {

	}

	/** Needs the token. Each send gives its own number, from 1, with the next answer. */
	private static final class PageRequest implements LastRequest<Integer> {

		private final List<Answer> answers;

		private int sends;

		PageRequest(Answer... answers) {
			this.answers = List.of(answers);
		}

		@Override
		public Set<String> itemNames() {
			return Set.of("accessToken");
		}

		@Override
		public Optional<RequestAddress> address() {
			return RequestAddress.of(externalSystemUrl(), List.of(), Map.of());
		}

		@Override
		public Result<Integer> send(StepItemValues stepValues) {
			sends++;
			return new Result<>(sends, answers.get(sends - 1));
		}

	}

	/** A notifier without output. */
	private static final class Silent implements Notifier {

		@Override
		public void info(String message) {
		}

		@Override
		public void error(String message) {
		}

		@Override
		public void error(String message, Throwable cause) {
		}

	}

}
