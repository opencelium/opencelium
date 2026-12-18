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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import org.bson.Document;
import org.bson.types.Binary;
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
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A connector test keeps the value of a step item with {@code lifetime} as the connector session of the connector, and
 * each later test of an OpenCelium user with {@code execute} on the connector uses the kept value and sends no
 * authentication step for it. The lifetime is a whole number of seconds, or a step reference to the step of the item,
 * and it starts at the full response of that step. A step reference that gives no whole number from 1 to 2147483647
 * keeps no value, and the test still uses the value. A kept value ends at the end of its lifetime, and the next test
 * then sends only the step of the ended value again and replaces its secret. Core keeps no value of a step item without
 * {@code lifetime} and no value of a computed item.
 * <p>
 * The read gives the field {@code session}: the status {@code none} with {@code null} as {@code expiresAt} without a
 * kept value and after the end of the lifetime, and the status {@code active} with the first end of a lifetime in ISO
 * 8601 and UTC after a test that kept a value. A kept value is 1 secret of the tenant, and no other document, no
 * response and no log line holds it. A
 * connector session is no change of the connector, so the test keeps the revision number. After a change of the
 * invoker, the read shows {@code none}, the next test sends the step again, and its connector session replaces the old
 * one with its secret. A connector that changes during a test keeps neither the result nor a value of that test.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}, which records each request in the order of arrival.
 * The invokers of the tests are {@link InvokerFiles#tokenDeskWithLifetime(String, String)}, whose test operation
 * {@code getStatus} (<code>GET {url}/status</code>) needs the step item {@code accessToken} of the step {@code login}
 * (<code>POST {url}/oauth/token</code>), and {@link InvokerFiles#chainDeskWithLifetime(String)}. Each connector has the
 * URL of the external system as {@code url}, so the make accepts the address of each request. The clock of the
 * application is a {@link MutableClock} that stays at the time that a test sets, so the full response of a step comes
 * at that time.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorSessionTest {

	private static final String TOKEN_FILE_NAME = "token-desk.xml";

	private static final String CHAIN_FILE_NAME = "chain-desk.xml";

	private static final String TOKEN_PATH = "/oauth/token";

	private static final String LOGIN_PATH = "/oauth/login";

	private static final String STATUS_PATH = "/status";

	/** The URL of the step {@code login} of the token desk. */
	private static final String LOGIN_URL = "{url}" + TOKEN_PATH;

	/** The lifetime of the step item in most tests, as the text of the attribute {@code lifetime}. */
	private static final String LIFETIME_TEXT = "3600";

	private static final Duration LIFETIME = Duration.ofSeconds(3600);

	/** A step reference to the field {@code expires_in} of the response of the step {@code login}. */
	private static final String LIFETIME_REFERENCE = "{#login.body.$.expires_in}";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SESSION = "$.session";

	/** The longest wait for a request at the external system and for the end of a test in another thread. */
	private static final Duration WAIT = Duration.ofSeconds(10);

	/** A whole second near the real time: a session JWT of the tests must be valid by the real time too. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.SECONDS);

	private static final MutableClock CLOCK = new MutableClock(START);

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSessionTest.class, () -> dataDir);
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
	 * The token endpoint gives another token to the second test, so the test request of the second test shows the token
	 * that it used: the kept token of the first test.
	 */
	@Test
	void connectorTestSendsNoStepAndUsesTheKeptTokenWhenATestKeptTheValueOfAStepItemWithALifetime() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		MvcTestResult first = test(connector);
		answerTheToken(newToken());

		MvcTestResult second = test(connector);

		assertOk("the first test", first);
		assertOk("the second test", second);
		assertThat(requestsAt(TOKEN_PATH)).as("the token requests of the 2 tests").isEqualTo(1);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests")
			.containsExactly("Bearer " + firstToken, "Bearer " + firstToken);
	}

	@Test
	void readShowsTheSessionActiveWithTheEndOfTheLifetimeWhenATestKeptTheValueOfAStepItemWithALifetime() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		assertNoSession("the read before the test", sessionOf(read(connector)));
		answerTheToken(newToken());
		answerTheStatus();

		MvcTestResult test = test(connector);

		assertOk("the test", test);
		assertActiveSession("the read after the test", sessionOf(read(connector)), START.plus(LIFETIME));
	}

	/**
	 * The owner shares the connector at {@code execute} with another OpenCelium user, who has no access level on the
	 * invoker. The token endpoint gives another token to the test of that OpenCelium user.
	 */
	@Test
	void connectorTestOfAUserWithExecuteSendsNoStepAndUsesTheKeptTokenWhenTheOwnerTestedTheConnectorBefore() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		LoggedInUser executor = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		assertThat(ConnectorRequests.share(mvc, connector.owner().sessionJwt(), connector.key(),
				InvokerRequests.shareBody(usernameOf(executor), "execute")))
			.as("the share of the connector at execute").hasStatusOk();
		String token = newToken();
		answerTheToken(token);
		answerTheStatus();
		assertOk("the test of the owner", test(connector));
		answerTheToken(newToken());

		MvcTestResult test = ConnectorRequests.test(mvc, executor.sessionJwt(), connector.key());

		assertOk("the test of the OpenCelium user with execute", test);
		assertThat(requestsAt(TOKEN_PATH)).as("the token requests of the 2 tests").isEqualTo(1);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests")
			.containsExactly("Bearer " + token, "Bearer " + token);
		assertActiveSession("the read of the owner after the 2 tests", sessionOf(read(connector)),
				START.plus(LIFETIME));
	}

	@Test
	void connectorTestSendsTheStepAtEachTestAndKeepsNoValueWhenTheStepItemHasNoLifetime() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDesk(LOGIN_URL));
		Set<String> secretsBefore = secretIds();
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		MvcTestResult first = test(connector);
		String secondToken = newToken();
		answerTheToken(secondToken);

		MvcTestResult second = test(connector);

		assertOk("the first test", first);
		assertOk("the second test", second);
		assertThat(requestsAt(TOKEN_PATH)).as("the token requests of the 2 tests").isEqualTo(2);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests")
			.containsExactly("Bearer " + firstToken, "Bearer " + secondToken);
		assertNoSession("the read after the 2 tests", sessionOf(read(connector)));
		assertThat(secretIds()).as("the secrets of the tenant after the 2 tests").isEqualTo(secretsBefore);
	}

	/**
	 * The test request names the step item {@code accessToken} of the step {@code exchange}, which has a lifetime, only
	 * through the computed item {@code bearer}. The step {@code exchange} needs the step item {@code sessionId} of the
	 * step {@code login}, which has no lifetime. The first test keeps 1 secret, the token, and neither the session ID
	 * nor the text of the computed item. The second test makes the computed item from the kept token and sends no step:
	 * neither the step of the kept value nor the step that only that step needs.
	 */
	@Test
	void connectorTestKeepsOnlyTheValueOfTheStepItemWithALifetimeWhenTheTestRequestNamesItThroughAComputedItem() {
		Connector connector = aConnectorOfANewOwner(CHAIN_FILE_NAME, InvokerFiles.chainDeskWithLifetime(LIFETIME_TEXT));
		answerJson(LOGIN_PATH, "{\"session\": \"Session-" + UUID.randomUUID() + "\"}");
		String token = newToken();
		answerTheToken(token);
		answerTheStatus();
		Set<String> secretsBefore = secretIds();
		assertOk("the first test", test(connector));
		Set<String> kept = minus(secretIds(), secretsBefore);
		externalSystem.server().resetRequests();

		MvcTestResult second = test(connector);

		assertThat(kept).as("the new secrets of the tenant after the first test").hasSize(1);
		assertThat(readSecret(kept.iterator().next())).as("the kept value").isEqualTo(token);
		assertOk("the second test", second);
		assertThat(requestsAtTheExternalSystem()).as("the requests of the second test")
			.containsExactly("GET " + STATUS_PATH);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the second test request")
			.containsExactly("Bearer " + token);
	}

	/**
	 * The lifetime is 60 seconds from the response of the step in the first test. 59 seconds later, a test still uses
	 * the kept token. 61 seconds after the first test, the kept token has ended, so the test sends the step again, keeps
	 * the new token for 60 seconds from the response of that step, and the secret of the old token is gone.
	 */
	@Test
	void connectorTestSendsTheStepAgainAndKeepsOnlyTheNewValueWhenTheLifetimeOfTheKeptValueEnded() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, "60"));
		Set<String> secretsBefore = secretIds();
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		assertOk("the first test", test(connector));
		CLOCK.set(START.plusSeconds(59));
		assertOk("the test before the end of the lifetime", test(connector));
		String newToken = newToken();
		answerTheToken(newToken);
		Instant afterTheEnd = START.plusSeconds(61);
		CLOCK.set(afterTheEnd);

		MvcTestResult test = test(connector);

		assertOk("the test after the end of the lifetime", test);
		assertThat(requestsAt(TOKEN_PATH)).as("the token requests of the 3 tests").isEqualTo(2);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 3 test requests")
			.containsExactly("Bearer " + firstToken, "Bearer " + firstToken, "Bearer " + newToken);
		assertActiveSession("the read after the test after the end of the lifetime", sessionOf(read(connector)),
				afterTheEnd.plusSeconds(60));
		assertThat(plaintextsOf(minus(secretIds(), secretsBefore))).as("the kept values after the 3 tests")
			.containsExactly(newToken);
	}

	/** The lifetime is 60 seconds. 61 seconds after the test, and before another test, the kept value has ended. */
	@Test
	void readShowsNoSessionWhenTheLifetimeOfTheKeptValueEndedBeforeAnotherTest() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, "60"));
		answerTheToken(newToken());
		answerTheStatus();
		assertOk("the test", test(connector));
		assertActiveSession("the read after the test", sessionOf(read(connector)), START.plusSeconds(60));
		CLOCK.set(START.plusSeconds(61));

		MvcTestResult read = read(connector);

		assertNoSession("the read after the end of the lifetime", sessionOf(read));
	}

	/**
	 * The step item {@code sessionId} of the step {@code login} has the lifetime 3600 seconds, and the step item
	 * {@code accessToken} of the step {@code exchange} has 60 seconds. The first test keeps both values, and the read
	 * shows the first end of a lifetime: the end of {@code accessToken}. 61 seconds later, {@code accessToken} has ended
	 * and {@code sessionId} has not, so the test sends the step {@code exchange} with the kept session ID, and not the
	 * step {@code login}. The read then shows the end of the new token, and the secrets hold the kept session ID and the
	 * new token.
	 */
	@Test
	void connectorTestSendsOnlyTheStepOfTheEndedValueAndTheReadShowsTheFirstEndWhenTwoKeptValuesHaveOtherLifetimes() {
		Connector connector = aConnectorOfANewOwner(CHAIN_FILE_NAME,
				InvokerFiles.chainDeskWithLifetimes(LIFETIME_TEXT, "60"));
		String session = "Session-" + UUID.randomUUID();
		answerJson(LOGIN_PATH, "{\"session\": \"" + session + "\"}");
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		Set<String> secretsBefore = secretIds();
		assertOk("the first test", test(connector));
		assertActiveSession("the read after the first test", sessionOf(read(connector)), START.plusSeconds(60));
		assertThat(plaintextsOf(minus(secretIds(), secretsBefore))).as("the kept values after the first test")
			.containsExactlyInAnyOrder(session, firstToken);
		String secondToken = newToken();
		answerTheToken(secondToken);
		Instant afterTheFirstEnd = START.plusSeconds(61);
		CLOCK.set(afterTheFirstEnd);
		externalSystem.server().resetRequests();

		MvcTestResult second = test(connector);

		assertOk("the second test", second);
		assertThat(requestsAtTheExternalSystem()).as("the requests of the second test")
			.containsExactly("POST " + TOKEN_PATH, "GET " + STATUS_PATH);
		assertThat(headersAt(TOKEN_PATH, "X-Session")).as("the header X-Session of the step exchange")
			.containsExactly(session);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the second test request")
			.containsExactly("Bearer " + secondToken);
		assertActiveSession("the read after the second test", sessionOf(read(connector)),
				afterTheFirstEnd.plusSeconds(60));
		assertThat(plaintextsOf(minus(secretIds(), secretsBefore))).as("the kept values after the second test")
			.containsExactlyInAnyOrder(session, secondToken);
	}

	/**
	 * The external system holds its answer to the step while the clock of the application moves 5 seconds, so the full
	 * response of the step comes 5 seconds after the start of the test, and the lifetime starts then.
	 */
	@Test
	void readShowsTheEndOfTheLifetimeFromTheFullResponseOfTheStepWhenTheStepAnswersLaterThanTheStartOfTheTest()
			throws Exception {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		answerTheToken(newToken());
		answerTheStatus();

		MvcTestResult test = testWithTheTokenAnswerHeld(connector, () -> CLOCK.advance(Duration.ofSeconds(5)));

		assertOk("the test", test);
		assertActiveSession("the read after the test", sessionOf(read(connector)),
				START.plusSeconds(5).plus(LIFETIME));
	}

	/**
	 * The lifetime is the step reference <code>{#login.body.$.expires_in}</code>, and the response of the step gives the
	 * number of seconds: also the smallest and the largest number that a lifetime can have, and a JSON string with a
	 * whole number, whose text is that number as for the value of a step item.
	 */
	@ParameterizedTest(name = "expires_in {0}")
	@MethodSource("wholeNumberLifetimes")
	void connectorTestKeepsTheValueForTheLifetimeOfTheResponseWhenTheLifetimeIsAStepReference(String expiresIn,
			long seconds) {
		Connector connector = aConnectorOfANewOwner(
				InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_REFERENCE));
		String token = newToken();
		answerTheToken(token, expiresIn);
		answerTheStatus();
		assertOk("the first test", test(connector));
		answerTheToken(newToken(), "120");

		MvcTestResult second = test(connector);

		assertOk("the second test", second);
		assertThat(requestsAt(TOKEN_PATH)).as("the token requests of the 2 tests").isEqualTo(1);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests")
			.containsExactly("Bearer " + token, "Bearer " + token);
		assertActiveSession("the read after the 2 tests", sessionOf(read(connector)), START.plusSeconds(seconds));
	}

	static Stream<Arguments> wholeNumberLifetimes() {
		return Stream.of(arguments("120", 120L), arguments("1", 1L), arguments("2147483647", 2147483647L),
				arguments("\"3600\"", 3600L));
	}

	/**
	 * The step reference of the lifetime finds a number that is not a whole number from 1 to 2147483647, a text that is
	 * not a number, {@code null}, or nothing. Core then uses the value for the test request and keeps no value, so each
	 * test sends the step.
	 */
	@ParameterizedTest(name = "expires_in {0}")
	@MethodSource("lifetimesWithoutAWholeNumber")
	void connectorTestUsesTheValueAndKeepsNoValueWhenTheLifetimeReferenceGivesNoWholeNumberFrom1To2147483647(
			String form, String expiresIn) {
		Connector connector = aConnectorOfANewOwner(
				InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_REFERENCE));
		Set<String> secretsBefore = secretIds();
		String firstToken = newToken();
		answerTheToken(firstToken, expiresIn);
		answerTheStatus();
		MvcTestResult first = test(connector);
		String secondToken = newToken();
		answerTheToken(secondToken, expiresIn);

		MvcTestResult second = test(connector);

		assertOk("the first test", first);
		assertOk("the second test", second);
		assertThat(requestsAt(TOKEN_PATH)).as("the token requests of the 2 tests").isEqualTo(2);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests")
			.containsExactly("Bearer " + firstToken, "Bearer " + secondToken);
		assertNoSession("the read after the 2 tests", sessionOf(read(connector)));
		assertThat(secretIds()).as("the secrets of the tenant after the 2 tests").isEqualTo(secretsBefore);
	}

	/** Each argument: a description, and the JSON text of {@code expires_in}, or {@code null} without the field. */
	static Stream<Arguments> lifetimesWithoutAWholeNumber() {
		return Stream.of(arguments("0", "0"), arguments("-1", "-1"), arguments("2147483648", "2147483648"),
				arguments("1.5", "1.5"), arguments("a text", "\"soon\""), arguments("null", "null"),
				arguments("not in the body", null));
	}

	/**
	 * The external system holds its answer to the step of the test. While core waits for the answer, the owner changes
	 * the description of the connector, which gives the connector a new revision number. The test gives its result, but
	 * core keeps neither the result nor the token of that test, and no secret of it stays in the secret storage.
	 */
	@Test
	void connectorTestKeepsNoValueAndNoResultWhenTheConnectorChangesDuringTheTest() throws Exception {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		answerTheToken(newToken());
		answerTheStatus();
		Set<String> secretsBefore = secretIds();

		MvcTestResult test = testWithTheTokenAnswerHeld(connector,
				() -> assertThat(ConnectorRequests.changeFields(mvc, connector.owner().sessionJwt(), connector.key(),
						FIRST_ETAG, "{\"description\": \"Changed during the test\"}"))
					.as("the change during the test").hasStatusOk());

		assertOk("the test during the change", test);
		MvcTestResult read = read(connector);
		assertThat(objectAt(read, "$.test")).as("the result of the read after the test")
			.containsEntry("status", "not-tested");
		assertNoSession("the read after the test", sessionOf(read));
		assertThat(secretIds()).as("the secrets of the tenant after the test").isEqualTo(secretsBefore);
	}

	/** The owner can still change the connector with the revision number of the read before the test. */
	@Test
	void connectorTestKeepsTheRevisionNumberWhenTheTestKeepsAValueOfAStepItem() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		answerTheToken(newToken());
		answerTheStatus();
		assertThat(etagOf(read(connector))).as("the header ETag before the test").isEqualTo(FIRST_ETAG);

		MvcTestResult test = test(connector);

		assertOk("the test", test);
		MvcTestResult read = read(connector);
		assertActiveSession("the read after the test", sessionOf(read), START.plus(LIFETIME));
		assertThat(etagOf(read)).as("the header ETag after the test").isEqualTo(FIRST_ETAG);
		assertThat(ConnectorRequests.changeFields(mvc, connector.owner().sessionJwt(), connector.key(), FIRST_ETAG,
				"{\"description\": \"Changed after the test\"}"))
			.as("the change with the revision number of the read before the test").hasStatusOk();
	}

	/**
	 * The second test uses the kept token. The token is in the secret storage of the tenant, which decrypts it, and in
	 * no other place: not in a document of a collection as a text or as bytes, also not as the plaintext of the
	 * ciphertext of its secret, and not in a response or a log line.
	 */
	@Test
	void connectorTestKeepsTheTokenOnlyAsASecretOfTheTenantAndShowsItInNoResponseAndNoLogLine(CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		String token = newToken();
		answerTheToken(token);
		answerTheStatus();
		Set<String> secretsBefore = secretIds();

		MvcTestResult first = test(connector);
		MvcTestResult second = test(connector);

		assertOk("the first test", first);
		assertOk("the second test", second);
		Set<String> kept = minus(secretIds(), secretsBefore);
		assertThat(kept).as("the new secrets of the tenant after the 2 tests").hasSize(1);
		assertThat(readSecret(kept.iterator().next())).as("the kept value").isEqualTo(token);
		for (String collection : mongo.getCollectionNames()) {
			for (Document document : mongo.getCollection(collection).find()) {
				assertNoPlaintext(document, collection, token);
			}
		}
		MvcTestResult read = read(connector);
		MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());
		assertThat(list).as("the list").hasStatusOk();
		Map<String, MvcTestResult> responses = Map.of("the first test", first, "the second test", second, "the read",
				read, "the list", list);
		responses.forEach((name, response) -> {
			assertThat(LoginRequests.bodyOf(response)).as("the body of %s", name).doesNotContain(token);
			assertThat(headerValuesOf(response)).as("the headers of %s", name).doesNotContain(token);
		});
		assertThat(output.getAll()).as("the log").doesNotContain(token);
	}

	/**
	 * The owner changes the description of the invoker, which gives the invoker a new revision number and keeps the URL
	 * of each request. The read then shows no connector session, and the next test sends the step again. Its connector
	 * session replaces the old one, so the secret of the old token is gone.
	 */
	@Test
	void readShowsNoSessionAndTheNextTestSendsTheStepAgainWhenTheInvokerOfTheConnectorChanges() {
		Connector connector = aConnectorOfANewOwner(InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, LIFETIME_TEXT));
		String firstToken = newToken();
		answerTheToken(firstToken);
		answerTheStatus();
		Set<String> secretsBefore = secretIds();
		assertOk("the first test", test(connector));
		Set<String> firstKept = minus(secretIds(), secretsBefore);
		assertThat(firstKept).as("the new secrets of the tenant after the first test").hasSize(1);
		changeTheDescriptionOfTheInvoker(connector);
		assertNoSession("the read after the change of the invoker", sessionOf(read(connector)));
		String secondToken = newToken();
		answerTheToken(secondToken);
		CLOCK.set(START.plusSeconds(10));

		MvcTestResult test = test(connector);

		assertOk("the test after the change of the invoker", test);
		assertThat(requestsAt(TOKEN_PATH)).as("the token requests of the 2 tests").isEqualTo(2);
		assertThat(headersAt(STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests")
			.containsExactly("Bearer " + firstToken, "Bearer " + secondToken);
		assertActiveSession("the read after the test after the change of the invoker", sessionOf(read(connector)),
				START.plusSeconds(10).plus(LIFETIME));
		Set<String> secondKept = minus(secretIds(), secretsBefore);
		assertThat(secondKept).as("the new secrets of the tenant after the 2 tests").hasSize(1)
			.doesNotContainAnyElementsOf(firstKept);
		assertThat(readSecret(secondKept.iterator().next())).as("the kept value after the 2 tests")
			.isEqualTo(secondToken);
	}

	/** Changes the description of the invoker of the connector with a change of some parts, as its owner. */
	private void changeTheDescriptionOfTheInvoker(Connector connector) {
		InvokerChanges.Read invoker = InvokerChanges.read(mvc, connector.owner(), connector.invokerKey());
		assertThat(InvokerRequests.patch(mvc, connector.owner().sessionJwt(), connector.invokerKey(), invoker.etag(),
				"{\"description\": \"The token desk of the tests.\"}"))
			.as("the change of the description of the invoker").hasStatusOk();
		assertThat(InvokerChanges.read(mvc, connector.owner(), connector.invokerKey()).etag())
			.as("the header ETag of the invoker after the change").isNotEqualTo(invoker.etag());
	}

	/** The token endpoint answers with the token, without the field {@code expires_in}. */
	private static void answerTheToken(String token) {
		answerJson(TOKEN_PATH, "{\"access_token\": \"" + token + "\", \"token_type\": \"Bearer\"}");
	}

	/**
	 * The token endpoint answers with the token and the field {@code expires_in}.
	 *
	 * @param expiresIn the JSON text of the value of {@code expires_in}, for example {@code 120}, {@code "soon"} or
	 *                  {@code null}; a Java {@code null} gives a body without the field
	 */
	private static void answerTheToken(String token, String expiresIn) {
		if (expiresIn == null) {
			answerTheToken(token);
			return;
		}
		answerJson(TOKEN_PATH, "{\"access_token\": \"" + token + "\", \"token_type\": \"Bearer\", \"expires_in\": "
				+ expiresIn + "}");
	}

	/**
	 * Tests the connector in another thread while the external system holds its answers. After the external system got
	 * the token request, and before it answers, the action runs; then the external system answers each request.
	 *
	 * @return the response of the test
	 */
	private MvcTestResult testWithTheTokenAnswerHeld(Connector connector, Runnable whileHeld) throws Exception {
		ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
		try {
			externalSystem.holdAnswers();
			Future<MvcTestResult> running = threads.submit(() -> test(connector));
			await().atMost(WAIT)
				.failFast("the test ended before the external system had its token request", running::isDone)
				.until(() -> requestsAt(TOKEN_PATH) == 1);
			whileHeld.run();
			externalSystem.release();
			return running.get(WAIT.toSeconds(), TimeUnit.SECONDS);
		}
		finally {
			externalSystem.release();
			threads.shutdownNow();
		}
	}

	/** The test operation gets the status code 200 without a body. */
	private static void answerTheStatus() {
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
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
		return objectAt(read, SESSION);
	}

	/** The connector session has the status {@code none} and {@code null} as {@code expiresAt}. */
	private static void assertNoSession(String description, Map<String, Object> session) {
		assertThat(session).as("the session of %s", description)
			.containsOnlyKeys("status", "expiresAt")
			.containsEntry("status", "none")
			.containsEntry("expiresAt", null);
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

	/** The 1 header {@code ETag} of the response. */
	private static String etagOf(MvcTestResult response) {
		List<String> etags = response.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag").hasSize(1);
		return etags.get(0);
	}

	/** The value of each header of the response, 1 line for each value. */
	private static String headerValuesOf(MvcTestResult response) {
		List<String> values = new ArrayList<>();
		response.getResponse().getHeaderNames()
			.forEach(name -> values.addAll(response.getResponse().getHeaders(name)));
		return String.join("\n", values);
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

	/** Each value of the document, also inside a subdocument, a list or as bytes, does not hold the plaintext. */
	private static void assertNoPlaintext(Object value, String place, String plaintext) {
		if (value instanceof Document document) {
			document.forEach((key, field) -> assertNoPlaintext(field, place + "." + key, plaintext));
		}
		else if (value instanceof List<?> list) {
			list.forEach(item -> assertNoPlaintext(item, place, plaintext));
		}
		else if (value instanceof String text) {
			assertThat(text).as(place).doesNotContain(plaintext);
		}
		else if (value instanceof Binary binary) {
			assertThat(Bytes.contains(binary.getData(), plaintext.getBytes(StandardCharsets.UTF_8))).as(place)
				.isFalse();
		}
	}

	/** The username of the OpenCelium user as the database holds it, for the body of a share. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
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
		return new Connector(owner, invokerKey, key);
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

}
