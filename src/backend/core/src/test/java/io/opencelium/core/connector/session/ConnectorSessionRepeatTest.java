package io.opencelium.core.connector.session;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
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
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A request of a connector test that uses a kept value and gets the status code 401 ends the connector session. Core
 * then sends the authentication steps again and repeats the request 1 time, for the test request and for an
 * authentication step. A second 401 gives {@code auth-failed}, and the status code 403, or 401 for a value that the
 * test got from its own step, gives no repeat. 2 tests of 1 connector at the same time in 1 core instance send the
 * authentication step of a kept value 1 time: the second test waits and uses the value that the first test kept.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}, which records each request in the order of arrival.
 * The invokers of the tests are {@link InvokerFiles#tokenDeskWithLifetime(String, String)}, whose test operation
 * {@code getStatus} (<code>GET {url}/status</code>) needs the step item {@code accessToken} of the step {@code login}
 * (<code>POST {url}/oauth/token</code>), and {@link InvokerFiles#chainDeskWithLifetimes(String, String)}. Each
 * connector has the URL of the external system as {@code url}, so the make accepts the address of each request. The
 * clock of the application is a {@link MutableClock} that stays at the time that a test sets.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorSessionRepeatTest {

	private static final String TOKEN_FILE_NAME = "token-desk.xml";

	private static final String CHAIN_FILE_NAME = "chain-desk.xml";

	private static final String TOKEN_PATH = "/oauth/token";

	private static final String LOGIN_PATH = "/oauth/login";

	private static final String STATUS_PATH = "/status";

	/** The URL of the step {@code login} of the token desk. */
	private static final String LOGIN_URL = "{url}" + TOKEN_PATH;

	/** The lifetime of the step item {@code accessToken} of the token desk, as the text of the attribute. */
	private static final String LIFETIME_TEXT = "3600";

	private static final Duration LIFETIME = Duration.ofSeconds(3600);

	private static final String TENANT_SECRETS = "tenant_secrets";

	/** The time of the second test of a connector, after the first test kept its values at {@link #START}. */
	private static final Duration LATER = Duration.ofSeconds(10);

	/**
	 * The time that the token endpoint takes for its answer in the test of 2 tests at the same time: both tests read the
	 * connector before either test can keep a value.
	 */
	private static final int TOKEN_DELAY_MILLIS = 2000;

	/** The longest wait for the end of a test in another thread. */
	private static final Duration WAIT = Duration.ofSeconds(20);

	/** A whole second near the real time: a session JWT of the tests must be valid by the real time too. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.SECONDS);

	private static final MutableClock CLOCK = new MutableClock(START);

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSessionRepeatTest.class, () -> dataDir);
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

	@Autowired
	MongoTemplate mongo;

	@Autowired
	SecretProvider secrets;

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

	/**
	 * The first test keeps the first token. The external system then refuses the first token with 401 and gives a new
	 * token to the step. The second test sends the test request with the kept token, then the step, then the test
	 * request with the new token, and keeps only the new token.
	 */
	@Test
	void connectorTestSendsTheStepAgainAndRepeatsTheTestRequestOnceWhenTheTestRequestGets401WithTheKeptToken() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		Set<String> secretsBefore = secretIds();
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		assertOk("the first test", test(connector));
		String newToken = newToken();
		answerTheToken(newToken);
		refuseTheStatusWith401For("Bearer " + firstToken);
		CLOCK.set(START.plus(LATER));
		externalSystem.server().resetRequests();

		MvcTestResult second = test(connector);

		assertOk("the second test", second);
		assertThat(requestsAtTheExternalSystem()).as("the requests of the second test")
			.containsExactly("GET " + STATUS_PATH, "POST " + TOKEN_PATH, "GET " + STATUS_PATH);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests of the second test")
			.containsExactly("Bearer " + firstToken, "Bearer " + newToken);
		assertActiveSession("the read after the second test", sessionOf(read(connector)),
				START.plus(LATER).plus(LIFETIME));
		assertThat(plaintextsOf(minus(secretIds(), secretsBefore))).as("the kept values after the second test")
			.containsExactly(newToken);
	}

	/** The external system refuses each token with 401, also the new token of the step. */
	@Test
	void connectorTestGivesAuthFailedAfterOneRepeatWhenTheRepeatedTestRequestGets401Again() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		assertOk("the first test", test(connector));
		String newToken = newToken();
		answerTheToken(newToken);
		answerTheStatusWith(401);
		CLOCK.set(START.plus(LATER));
		externalSystem.server().resetRequests();

		MvcTestResult second = test(connector);

		assertThat(second).as("the second test").hasStatusOk();
		assertThat(objectAt(second, "$")).as("the result of the second test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", 401)
			.containsEntry("step", null);
		assertThat(requestsAtTheExternalSystem()).as("the requests of the second test")
			.containsExactly("GET " + STATUS_PATH, "POST " + TOKEN_PATH, "GET " + STATUS_PATH);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests of the second test")
			.containsExactly("Bearer " + firstToken, "Bearer " + newToken);
	}

	/** The external system refuses the kept token with 403, which is no reason to send the step again. */
	@Test
	void connectorTestGivesAuthFailedAndSendsNoStepAndNoRepeatWhenTheTestRequestGets403WithTheKeptToken() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		assertOk("the first test", test(connector));
		answerTheToken(newToken());
		answerTheStatusWith(403);
		CLOCK.set(START.plus(LATER));
		externalSystem.server().resetRequests();

		MvcTestResult second = test(connector);

		assertThat(second).as("the second test").hasStatusOk();
		assertThat(objectAt(second, "$")).as("the result of the second test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", 403);
		assertThat(requestsAtTheExternalSystem()).as("the requests of the second test")
			.containsExactly("GET " + STATUS_PATH);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the test request of the second test")
			.containsExactly("Bearer " + firstToken);
	}

	/** The connector has no kept value, so the test request uses the token of the step of this test. */
	@Test
	void connectorTestGivesAuthFailedAndSendsNoRepeatWhenTheTestRequestGets401WithTheTokenOfTheStepOfTheTest() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		answerTheToken(newToken());
		answerTheStatusWith(401);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(objectAt(test, "$")).as("the result of the test")
			.containsEntry("status", "auth-failed")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", 401);
		assertThat(requestsAtTheExternalSystem()).as("the requests of the test")
			.containsExactly("POST " + TOKEN_PATH, "GET " + STATUS_PATH);
	}

	/**
	 * The step item {@code sessionId} of the step {@code login} has the lifetime 3600 seconds, and the step item
	 * {@code accessToken} of the step {@code exchange} has 60 seconds. 61 seconds after the first test, only the session
	 * ID is valid, so the second test sends the step {@code exchange} with the kept session ID. The external system
	 * refuses that session ID with 401. The second test then sends {@code login}, {@code exchange} with the new session
	 * ID, and the test request with the new token.
	 */
	@Test
	void connectorTestSendsTheStepsAgainAndThenTheTestRequestWhenAStepGets401WithAKeptValue() {
		Connector connector = aConnectorOfANewOwner(CHAIN_FILE_NAME,
				InvokerFiles.chainDeskWithLifetimes(LIFETIME_TEXT, "60"));
		String firstSession = "Session-" + UUID.randomUUID();
		answerJson(LOGIN_PATH, "{\"session\": \"" + firstSession + "\"}");
		answerTheToken(newToken());
		answerTheStatus();
		assertOk("the first test", test(connector));
		String newSession = "Session-" + UUID.randomUUID();
		answerJson(LOGIN_PATH, "{\"session\": \"" + newSession + "\"}");
		String newToken = newToken();
		answerTheToken(newToken);
		externalSystem.server().stubFor(post(urlPathEqualTo(TOKEN_PATH)).withHeader("X-Session", equalTo(firstSession))
			.willReturn(aResponse().withStatus(401)));
		Instant afterTheFirstEnd = START.plusSeconds(61);
		CLOCK.set(afterTheFirstEnd);
		externalSystem.server().resetRequests();

		MvcTestResult second = test(connector);

		assertOk("the second test", second);
		assertThat(requestsAtTheExternalSystem()).as("the requests of the second test")
			.containsExactly("POST " + TOKEN_PATH, "POST " + LOGIN_PATH, "POST " + TOKEN_PATH, "GET " + STATUS_PATH);
		assertThat(headersAt(TOKEN_PATH, "X-Session")).as("the header X-Session of the 2 requests of the step exchange")
			.containsExactly(firstSession, newSession);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the test request of the second test")
			.containsExactly("Bearer " + newToken);
		assertActiveSession("the read after the second test", sessionOf(read(connector)),
				afterTheFirstEnd.plusSeconds(60));
	}

	/**
	 * The connector has no kept value. The token endpoint answers after {@value #TOKEN_DELAY_MILLIS} milliseconds, and the
	 * 2 tests start at the same time, so each test reads the connector before a test keeps the token. The external
	 * system gets 1 token request, and both test requests have the token of that request.
	 */
	@Test
	void connectorTestSendsTheStepOnceWhenTwoTestsOfTheConnectorNeedTheKeptValueAtTheSameTime() throws Exception {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		String token = newToken();
		externalSystem.server().stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"access_token\": \"" + token + "\", \"token_type\": \"Bearer\"}")
			.withFixedDelay(TOKEN_DELAY_MILLIS)));
		answerTheStatus();

		List<MvcTestResult> tests = atTheSameTime(() -> test(connector), () -> test(connector));

		assertOk("the first test", tests.get(0));
		assertOk("the second test", tests.get(1));
		assertThat(requestsAt(TOKEN_PATH)).as("the token requests of the 2 tests").isEqualTo(1);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests")
			.containsExactly("Bearer " + token, "Bearer " + token);
		assertActiveSession("the read after the 2 tests", sessionOf(read(connector)), START.plus(LIFETIME));
	}

	/**
	 * Runs the calls on their own threads, each after all threads are ready.
	 *
	 * @return the result of each call, in the order of the calls
	 */
	@SafeVarargs
	private static List<MvcTestResult> atTheSameTime(Callable<MvcTestResult>... calls) throws Exception {
		ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
		CountDownLatch ready = new CountDownLatch(calls.length);
		CountDownLatch go = new CountDownLatch(1);
		try {
			List<Future<MvcTestResult>> running = new ArrayList<>();
			for (Callable<MvcTestResult> call : calls) {
				running.add(threads.submit(() -> {
					ready.countDown();
					go.await();
					return call.call();
				}));
			}
			assertThat(ready.await(WAIT.toSeconds(), TimeUnit.SECONDS)).as("the threads of the tests are ready").isTrue();
			go.countDown();
			List<MvcTestResult> results = new ArrayList<>();
			for (Future<MvcTestResult> each : running) {
				results.add(each.get(WAIT.toSeconds(), TimeUnit.SECONDS));
			}
			return results;
		}
		finally {
			go.countDown();
			threads.shutdownNow();
		}
	}

	/** The token endpoint answers with the token, without the field {@code expires_in}. */
	private static void answerTheToken(String token) {
		answerJson(TOKEN_PATH, "{\"access_token\": \"" + token + "\", \"token_type\": \"Bearer\"}");
	}

	/** The test operation gets the status code 200 without a body. */
	private static void answerTheStatus() {
		answerTheStatusWith(200);
	}

	/** Each test request gets the status code without a body; the last answer of a path applies. */
	private static void answerTheStatusWith(int statusCode) {
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)));
	}

	/** The test request gets the status code 401 when its header {@code Authorization} has the value. */
	private static void refuseTheStatusWith401For(String authorization) {
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH))
			.withHeader(HttpHeaders.AUTHORIZATION, equalTo(authorization))
			.willReturn(aResponse().withStatus(401)));
	}

	/** Each {@code POST} to the path gets the status code 200 and the JSON body; the last answer of a path applies. */
	private static void answerJson(String path, String body) {
		externalSystem.server().stubFor(post(urlPathEqualTo(path))
			.willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body)));
	}

	/** The number of requests to the path that the external system got since the last reset. */
	private static int requestsAt(String path) {
		return externalSystem.server().findAll(anyRequestedFor(urlPathEqualTo(path))).size();
	}

	/** The method and the path of each request at the external system, in the order of arrival. */
	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.server().findAll(anyRequestedFor(anyUrl())).stream()
			.map(request -> request.getMethod().getName() + " " + request.getUrl())
			.toList();
	}

	/** The value of the header in each request to the path at the external system, in the order of arrival. */
	private static List<String> headersAt(String path, String name) {
		return externalSystem.server().findAll(anyRequestedFor(urlPathEqualTo(path))).stream()
			.map(request -> request.getHeader(name))
			.toList();
	}

	/** The test succeeded with the result {@code ok}. */
	private static void assertOk(String description, MvcTestResult test) {
		assertThat(test).as(description).hasStatusOk();
		assertThat(objectAt(test, "$")).as("the result of %s", description).containsEntry("status", "ok");
	}

	/** The field {@code session} of a read. */
	private static Map<String, Object> sessionOf(MvcTestResult read) {
		return objectAt(read, "$.session");
	}

	/** The connector session is {@code active}, and {@code expiresAt} is the instant in ISO 8601 with the offset of UTC. */
	private static void assertActiveSession(String description, Map<String, Object> session, Instant expiresAt) {
		assertThat(session).as("the session of %s", description)
			.containsOnlyKeys("status", "expiresAt")
			.containsEntry("status", "active");
		assertThat(session.get("expiresAt")).as("expiresAt of %s", description).isInstanceOf(String.class);
		OffsetDateTime time = OffsetDateTime.parse((String) session.get("expiresAt"));
		assertThat(time.getOffset()).as("the offset of expiresAt of %s", description).isEqualTo(ZoneOffset.UTC);
		assertThat(time.toInstant()).as("expiresAt of %s", description).isEqualTo(expiresAt);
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

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

	/** @return the IDs without the removed ones, as a new set */
	private static Set<String> minus(Set<String> ids, Set<String> removed) {
		Set<String> result = new HashSet<>(ids);
		result.removeAll(removed);
		return result;
	}

	/** The value of each secret of the self-host tenant, which the secret storage decrypts. */
	private List<String> plaintextsOf(Set<String> ids) {
		return ids.stream().map(this::readSecret).toList();
	}

	/** The value of a secret of the self-host tenant, which the secret storage decrypts. */
	private String readSecret(String id) {
		byte[] value = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.read(new SecretReference(TenantId.SELF_HOST, id)));
		return new String(value, StandardCharsets.UTF_8);
	}

	/** A token that occurs in no other place. */
	private static String newToken() {
		return "Token-" + UUID.randomUUID();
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

	/** {@link #aConnectorOfANewOwner(String, String)} with the file name of the token desk. */
	private Connector aConnectorOfANewOwner(String file) {
		return aConnectorOfANewOwner(TOKEN_FILE_NAME, file);
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker file, which has the items {@code url} and
	 * {@code clientSecret}, and its connector {@code Token Prod} with the URL of the external system as {@code url} and
	 * a protected value of {@code clientSecret}.
	 */
	private Connector aConnectorOfANewOwner(String fileName, String file) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, fileName, file);
		Map<String, String> values = new HashMap<>();
		values.put("url", externalSystem.url());
		values.put("clientSecret", "Secret-" + UUID.randomUUID());
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Token Prod", invokerKey, values).toString()));
		return new Connector(owner, key);
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner the logged-in owner of the connector and of its invoker
	 * @param key   the connector key
	 */
	private record Connector(LoggedInUser owner, String key) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

}
