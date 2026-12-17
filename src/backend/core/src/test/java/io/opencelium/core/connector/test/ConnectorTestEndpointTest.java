package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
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
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The test of a connector sends the test operation of its invoker with the values of the connector and gives the result
 * with the status code 200: the fields {@code status}, {@code testedAt}, {@code reason}, {@code statusCode},
 * {@code step} and {@code message}. A {@code 2XX} status code gives {@code ok} without a reason, 401 and 403 give
 * {@code auth-failed} with the reason {@code status-code}, and each other status code, also a redirect, gives
 * {@code down} with the reason {@code status-code}. Core follows no redirect. {@code testedAt} is the time of the clock
 * of the application in ISO 8601 and UTC. Core keeps the result, and the read and each list entry show the last result
 * in the field {@code test}; a connector without a test shows {@code not-tested} with {@code null} in the other 5
 * fields. The result is not a change of the connector, so it keeps the revision number. No response and no log line
 * holds a protected value, a header or a body of the external system.
 * <p>
 * Core sends no request and keeps the stored result in the 4 cases of a test without a request, with the status code
 * 409 and the error code of the first case that applies: {@code no-test-operation} when the invoker has no test
 * operation, {@code values-missing} with the field {@code missing} when a required item has no value,
 * {@code no-address} when the URL of the test has no address, and {@code new-address} with the field {@code address}
 * when its address is not an accepted address: after a change of the invoker, and after a new public value without
 * {@code acceptAddresses}. After a change of the values with {@code "acceptAddresses": true} by the owner, the test
 * sends its request to the new address. When the connector changes during a test, the test gives its result with the
 * status code 200, but core keeps no result of that test.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}. The invoker of the tests is
 * {@link InvokerFiles#statusDesk}, and its test operation {@code getStatus} is <code>GET {url}/status</code> with the
 * header <code>X-Api-Key: {apiKey}</code>. Each connector has the URL of the external system as its value of
 * {@code url}, so its accepted address is that URL. The same server under the host name {@code localhost}, and a
 * second WireMock server on another port, are new addresses.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorTestEndpointTest {

	private static final String STATUS_FILE_NAME = "status-desk.xml";

	private static final String STATUS_PATH = "/status";

	private static final String TEST_URL = "{url}" + STATUS_PATH;

	private static final String TARGET_PATH = "/elsewhere";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String TEST = "$.test";

	/** The longest wait for a request at the external system and for the end of a test in another thread. */
	private static final Duration WAIT = Duration.ofSeconds(10);

	/** 2 more required items, 1 public and 1 protected, which the connectors of the tests have no value for. */
	private static final String REQUIRED_ITEMS = """

			    <item name="region" access="public" required="true"/>
			    <item name="token" access="protected" required="true"/>""";

	/** A whole second near the real time: a session JWT of the tests must be valid by the real time too. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.SECONDS);

	private static final MutableClock CLOCK = new MutableClock(START);

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestEndpointTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.close();
	}

	@BeforeEach
	void resetTheClockAndTheExternalSystem() {
		CLOCK.set(START);
		externalSystem.server().resetAll();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 200, 204 })
	void connectorTestGivesOkWithTheTimeAndTheStatusCodeWhenTheExternalSystemAnswersWithA2xxStatusCode(int statusCode) {
		Connector connector = aConnectorOfANewOwner();
		answer(statusCode);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertResult("the test", resultAt(test, "$"), "ok", null, statusCode, START);
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey())));
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.hasSize(1);
	}

	/** The second test is 1 minute later and gets 503, so the read and the list show the second result. */
	@Test
	void readAndListShowTheResultOfTheLastTestWhenTheConnectorWasTested() {
		Connector connector = aConnectorOfANewOwner();
		answer(200);
		assertThat(test(connector)).as("the first test").hasStatusOk();
		CLOCK.advance(Duration.ofMinutes(1));
		answer(503);

		MvcTestResult test = test(connector);

		assertThat(test).as("the second test").hasStatusOk();
		Instant testedAt = START.plus(Duration.ofMinutes(1));
		assertResult("the second test", resultAt(test, "$"), "down", "status-code", 503, testedAt);
		assertResult("the read", resultAt(read(connector), TEST), "down", "status-code", 503, testedAt);
		assertResult("the list", listedResultOf(connector), "down", "status-code", 503, testedAt);
	}

	@Test
	void readAndListShowNotTestedWithoutTimeReasonAndStatusCodeWhenTheConnectorWasNeverTested() {
		Connector connector = aConnectorOfANewOwner();

		Map<String, Object> read = resultAt(read(connector), TEST);
		Map<String, Object> listed = listedResultOf(connector);

		for (Map<String, Object> result : List.of(read, listed)) {
			assertThat(result).as("the result of a connector without a test")
				.containsEntry("status", "not-tested")
				.containsEntry("testedAt", null)
				.containsEntry("reason", null)
				.containsEntry("statusCode", null);
		}
	}

	/** The owner can still change the connector with the revision number of the read before the test. */
	@Test
	void connectorTestKeepsTheRevisionNumberWhenCoreKeepsTheResult() {
		Connector connector = aConnectorOfANewOwner();
		answer(200);
		assertThat(etagOf(read(connector))).as("the header ETag before the test").isEqualTo(FIRST_ETAG);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		MvcTestResult read = read(connector);
		assertThat(etagOf(read)).as("the header ETag after the test").isEqualTo(FIRST_ETAG);
		assertResult("the read", resultAt(read, TEST), "ok", null, 200, START);
		assertThat(ConnectorRequests.changeFields(mvc, connector.owner().sessionJwt(), connector.key(), FIRST_ETAG,
				"{\"description\": \"Changed after the test\"}"))
			.as("the change with the revision number of the read before the test").hasStatusOk();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 401, 403 })
	void connectorTestGivesAuthFailedWithTheReasonStatusCodeWhenTheExternalSystemAnswers401Or403(int statusCode) {
		Connector connector = aConnectorOfANewOwner();
		answer(statusCode);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertResult("the test", resultAt(test, "$"), "auth-failed", "status-code", statusCode, START);
		assertResult("the read", resultAt(read(connector), TEST), "auth-failed", "status-code", statusCode, START);
	}

	/**
	 * The protected value is the value of the request header {@code X-Api-Key}. The answer of the external system has a
	 * header and a body with values that occur in no other place.
	 */
	@Test
	void connectorTestShowsNoProtectedValueHeaderOrBodyInAResponseOrTheLogWhenTheExternalSystemRefusesTheCredential(
			CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner();
		String headerValue = "Header-" + UUID.randomUUID();
		String bodyValue = "Body-" + UUID.randomUUID();
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(401)
			.withHeader("WWW-Authenticate", "Bearer realm=\"" + headerValue + "\"")
			.withHeader("Content-Type", "application/json")
			.withBody("{\"error\": \"" + bodyValue + "\"}")));

		MvcTestResult test = test(connector);
		MvcTestResult read = read(connector);
		MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());

		assertThat(test).as("the test").hasStatusOk();
		assertResult("the test", resultAt(test, "$"), "auth-failed", "status-code", 401, START);
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey())));
		String[] hidden = { connector.apiKey(), headerValue, bodyValue };
		Map<String, MvcTestResult> responses = Map.of("the test", test, "the read", read, "the list", list);
		responses.forEach((name, response) -> {
			assertThat(LoginRequests.bodyOf(response)).as("the body of %s", name).doesNotContain(hidden);
			assertThat(headerValuesOf(response)).as("the headers of %s", name).doesNotContain(hidden);
		});
		assertThat(output.getAll()).as("the log").doesNotContain(hidden);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 404, 500, 503 })
	void connectorTestGivesDownWithTheReasonStatusCodeWhenTheExternalSystemAnswersWithAnotherErrorStatusCode(
			int statusCode) {
		Connector connector = aConnectorOfANewOwner();
		answer(statusCode);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertResult("the test", resultAt(test, "$"), "down", "status-code", statusCode, START);
		assertResult("the read", resultAt(read(connector), TEST), "down", "status-code", statusCode, START);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 302, 307 })
	void connectorTestGivesDownWithTheReasonStatusCodeAndSendsNoRequestToTheTargetWhenTheExternalSystemAnswersWithARedirect(
			int statusCode) {
		Connector connector = aConnectorOfANewOwner();
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(statusCode).withHeader("Location", externalSystem.url() + TARGET_PATH)));
		externalSystem.server().stubFor(get(urlPathEqualTo(TARGET_PATH)).willReturn(aResponse().withStatus(200)));

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertResult("the test", resultAt(test, "$"), "down", "status-code", statusCode, START);
		externalSystem.server().verify(1, anyRequestedFor(urlPathEqualTo(STATUS_PATH)));
		externalSystem.server().verify(0, anyRequestedFor(urlPathEqualTo(TARGET_PATH)));
	}

	@Test
	void connectorTestGivesNoTestOperationAndSendsNoRequestAndKeepsTheResultWhenTheInvokerHasNoTestOperation() {
		Connector connector = aTestedConnector();
		replaceTheInvoker(connector, InvokerFiles.statusDesk(TEST_URL, false, ""));
		Kept before = keptOf(connector);

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "no-test-operation");
		assertNoRequestAndKept(connector, before);
	}

	@Test
	void connectorTestGivesValuesMissingWithEachItemWithoutAValueAndKeepsTheResultWhenRequiredItemsHaveNoValue() {
		Connector connector = aTestedConnector();
		replaceTheInvoker(connector, InvokerFiles.statusDesk(TEST_URL, true, REQUIRED_ITEMS));
		Kept before = keptOf(connector);

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "values-missing");
		assertThat(test).bodyJson().extractingPath("$.missing").asArray().as("the field missing")
			.containsExactlyInAnyOrder("region", "token");
		assertNoRequestAndKept(connector, before);
	}

	/**
	 * A protected item in the port gives the URL no address. The protected value is the port of the external system,
	 * so a request that core sends by mistake reaches the external system.
	 */
	@Test
	void connectorTestGivesNoAddressAndSendsNoRequestAndKeepsTheResultWhenTheUrlOfTheTestHasNoAddress() {
		Connector connector = aTestedConnector(String.valueOf(externalSystem.server().port()));
		replaceTheInvoker(connector, InvokerFiles.statusDesk("http://127.0.0.1:{apiKey}" + STATUS_PATH, true, ""));
		Kept before = keptOf(connector);

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "no-address");
		assertNoRequestAndKept(connector, before);
	}

	/** The changed invoker sends the test to the same server under the host name {@code localhost}. */
	@Test
	void connectorTestGivesNewAddressWithTheAddressAndSendsNoRequestWhenTheInvokerChangesTheUrlToANewAddress() {
		Connector connector = aTestedConnector();
		replaceTheInvoker(connector, InvokerFiles.statusDesk(externalSystem.localhostUrl() + STATUS_PATH, true, ""));
		Kept before = keptOf(connector);

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "new-address");
		assertThat(test).bodyJson().extractingPath("$.address").as("the field address")
			.isEqualTo(externalSystem.localhostUrl());
		assertNoRequestAndKept(connector, before);
	}

	/** The owner changes the public value of the host without {@code acceptAddresses}. */
	@Test
	void connectorTestGivesNewAddressWithTheAddressAndSendsNoRequestWhenANewPublicValueGivesANewAddress() {
		Connector connector = aTestedConnector();
		assertThat(ConnectorRequests.changeValues(mvc, connector.owner().sessionJwt(), connector.key(), FIRST_ETAG,
				"{\"values\": {\"url\": \"" + externalSystem.localhostUrl() + "\"}}"))
			.as("the change of the public value").hasStatusOk();
		Kept before = keptOf(connector);

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "new-address");
		assertThat(test).bodyJson().extractingPath("$.address").as("the field address")
			.isEqualTo(externalSystem.localhostUrl());
		assertNoRequestAndKept(connector, before);
	}

	/** The changed invoker has items without a value and a new address: values-missing comes before new-address. */
	@Test
	void connectorTestGivesValuesMissingWhenRequiredItemsHaveNoValueAndTheUrlHasANewAddress() {
		Connector connector = aTestedConnector();
		replaceTheInvoker(connector,
				InvokerFiles.statusDesk(externalSystem.localhostUrl() + STATUS_PATH, true, REQUIRED_ITEMS));
		Kept before = keptOf(connector);

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "values-missing");
		assertNoRequestAndKept(connector, before);
	}

	/**
	 * The changed invoker sends the test to a second external system, a new address. After the acceptance of the owner,
	 * the test reaches the second external system with the values of the connector.
	 */
	@Test
	void connectorTestGivesOkAndReachesTheNewAddressWhenTheOwnerAcceptsTheAddressesAfterAnInvokerChange() {
		try (FakeExternalSystem moved = new FakeExternalSystem()) {
			moved.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
			Connector connector = aConnectorOfANewOwner();
			replaceTheInvoker(connector, InvokerFiles.statusDesk(moved.url() + STATUS_PATH, true, ""));
			MvcTestResult refused = test(connector);
			LoginRequests.assertProblem(refused, HttpStatus.CONFLICT, "new-address");
			assertThat(moved.server().findAll(anyRequestedFor(anyUrl()))).as("the requests before the acceptance")
				.isEmpty();
			assertThat(ConnectorRequests.changeValues(mvc, connector.owner().sessionJwt(), connector.key(), FIRST_ETAG,
					"{\"acceptAddresses\": true}"))
				.as("the acceptance of the owner").hasStatusOk();
			CLOCK.advance(Duration.ofMinutes(1));

			MvcTestResult test = test(connector);

			assertThat(test).as("the test after the acceptance").hasStatusOk();
			assertResult("the test after the acceptance", resultAt(test, "$"), "ok", null, 200,
					START.plus(Duration.ofMinutes(1)));
			moved.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
				.withHeader("X-Api-Key", equalTo(connector.apiKey())));
			assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl())))
				.as("the requests at the address of the make").isEmpty();
		}
	}

	/**
	 * The external system holds its answer 503 to the second test. While core waits for the answer, the owner changes
	 * the description of the connector. The second test gives its result as each other test, but core keeps no result
	 * of it, so the read shows the result of the first test.
	 */
	@Test
	void connectorTestGivesTheResultAndKeepsNoResultWhenTheConnectorChangesDuringTheTest() throws Exception {
		Connector connector = aTestedConnector();
		Map<String, Object> before = resultAt(read(connector), TEST);
		CLOCK.advance(Duration.ofMinutes(1));
		answer(503);
		ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
		MvcTestResult test;
		try {
			externalSystem.holdAnswers();
			Future<MvcTestResult> running = threads.submit(() -> test(connector));
			await().atMost(WAIT)
				.failFast("the test ended before the external system had its request", running::isDone)
				.until(() -> externalSystem.server().findAll(getRequestedFor(urlPathEqualTo(STATUS_PATH))).size() == 1);
			assertThat(ConnectorRequests.changeFields(mvc, connector.owner().sessionJwt(), connector.key(), FIRST_ETAG,
					"{\"description\": \"Changed during the test\"}"))
				.as("the change during the test").hasStatusOk();
			externalSystem.release();
			test = running.get(WAIT.toSeconds(), TimeUnit.SECONDS);
		}
		finally {
			externalSystem.release();
			threads.shutdownNow();
		}

		assertThat(test).as("the test during the change").hasStatusOk();
		assertResult("the test during the change", resultAt(test, "$"), "down", "status-code", 503,
				START.plus(Duration.ofMinutes(1)));
		assertThat(resultAt(read(connector), TEST)).as("the result after the test").isEqualTo(before);
	}

	/** The external system answers the test operation with the status code and no body. */
	private static void answer(int statusCode) {
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)));
	}

	/**
	 * The result has the status, the reason and the status code, and {@code testedAt} is the instant in ISO 8601 with
	 * the offset of UTC.
	 */
	private static void assertResult(String description, Map<String, Object> result, String status, String reason,
			Integer statusCode, Instant testedAt) {
		assertThat(result).as("the result of %s", description)
			.containsEntry("status", status)
			.containsEntry("reason", reason)
			.containsEntry("statusCode", statusCode)
			.containsKey("testedAt");
		assertThat(result.get("testedAt")).as("testedAt of %s", description).isInstanceOf(String.class);
		OffsetDateTime time = OffsetDateTime.parse((String) result.get("testedAt"));
		assertThat(time.getOffset()).as("the offset of testedAt of %s", description).isEqualTo(ZoneOffset.UTC);
		assertThat(time.toInstant()).as("testedAt of %s", description).isEqualTo(testedAt);
	}

	/** The JSON object at the path of the body of the response. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> resultAt(MvcTestResult response, String path) {
		Object result = JsonPath.using(Configuration.defaultConfiguration().addOptions(Option.SUPPRESS_EXCEPTIONS))
			.parse(LoginRequests.bodyOf(response))
			.read(path);
		assertThat(result).as("the result at %s", path).isInstanceOf(Map.class);
		return (Map<String, Object>) result;
	}

	/** The field {@code test} of the entry of the connector in the list of its owner. */
	@SuppressWarnings("unchecked")
	private Map<String, Object> listedResultOf(Connector connector) {
		MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());
		assertThat(list).as("the list").hasStatusOk();
		List<Object> results = JsonPath.read(LoginRequests.bodyOf(list),
				"$[?(@.key == '" + connector.key() + "')].test");
		assertThat(results).as("the field test of the entry of the connector").hasSize(1);
		assertThat(results.get(0)).as("the field test of the entry of the connector").isInstanceOf(Map.class);
		return (Map<String, Object>) results.get(0);
	}

	/** The value of each header of the response, 1 line for each value. */
	private static String headerValuesOf(MvcTestResult response) {
		List<String> values = new ArrayList<>();
		response.getResponse().getHeaderNames()
			.forEach(name -> values.addAll(response.getResponse().getHeaders(name)));
		return String.join("\n", values);
	}

	/**
	 * The external system got no request since the last reset of its requests, and the read gives the same revision
	 * number and the same field {@code test} as before the test.
	 */
	private void assertNoRequestAndKept(Connector connector, Kept before) {
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.isEmpty();
		assertThat(keptOf(connector)).as("the revision number and the result after the test").isEqualTo(before);
	}

	/** The revision number and the field {@code test} of the read of the owner. */
	private Kept keptOf(Connector connector) {
		MvcTestResult read = read(connector);
		return new Kept(etagOf(read), resultAt(read, TEST));
	}

	/**
	 * A connector of a new owner with the result {@code ok} of a test, and an external system without a record of the
	 * request of that test.
	 */
	private Connector aTestedConnector() {
		return aTestedConnector("Key-" + UUID.randomUUID());
	}

	/** {@link #aTestedConnector()} with the protected value of {@code apiKey}. */
	private Connector aTestedConnector(String apiKey) {
		Connector connector = aConnectorOfANewOwner(apiKey);
		answer(200);
		MvcTestResult test = test(connector);
		assertThat(test).as("the first test").hasStatusOk();
		assertResult("the first test", resultAt(test, "$"), "ok", null, 200, START);
		externalSystem.server().resetRequests();
		return connector;
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker, and its connector {@code Status Prod} with the URL of
	 * the external system as {@code url} and a protected value that occurs in no other place as {@code apiKey}.
	 */
	private Connector aConnectorOfANewOwner() {
		return aConnectorOfANewOwner("Key-" + UUID.randomUUID());
	}

	/** {@link #aConnectorOfANewOwner()} with the protected value of {@code apiKey}. */
	private Connector aConnectorOfANewOwner(String apiKey) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, STATUS_FILE_NAME,
				InvokerFiles.statusDesk(TEST_URL, true, ""));
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Status Prod", invokerKey, Map.of("url", externalSystem.url(), "apiKey", apiKey)).toString()));
		return new Connector(owner, invokerKey, key, apiKey);
	}

	/** Replaces the invoker of the owner with an upload with {@code replace=true} of the file. */
	private void replaceTheInvoker(Connector connector, String file) {
		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, connector.owner().sessionJwt(),
				InvokerRequests.xmlFile(STATUS_FILE_NAME, file));
		assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the upload")
			.containsExactly(connector.invokerKey());
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(replace), "$[0].result")).as("the result of the upload")
			.isEqualTo("replaced");
	}

	private MvcTestResult test(Connector connector) {
		return ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
	}

	/** The read of the connector by its owner, which must succeed. */
	private MvcTestResult read(Connector connector) {
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		assertThat(read).as("the read of the connector").hasStatusOk();
		return read;
	}

	/** The 1 header {@code ETag} of the response. */
	private static String etagOf(MvcTestResult response) {
		List<String> etags = response.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag").hasSize(1);
		return etags.get(0);
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner      the logged-in owner of the connector and of its invoker
	 * @param invokerKey the invoker key
	 * @param key        the connector key
	 * @param apiKey     the protected value of {@code apiKey}
	 */
	private record Connector(LoggedInUser owner, String invokerKey, String key, String apiKey) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

	/**
	 * What a test without a request keeps.
	 *
	 * @param etag   the header {@code ETag} of the read
	 * @param result the field {@code test} of the read
	 */
	private record Kept(String etag, Map<String, Object> result) {

	}

}
