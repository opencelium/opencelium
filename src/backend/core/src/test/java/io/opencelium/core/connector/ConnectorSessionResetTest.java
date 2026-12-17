package io.opencelium.core.connector;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import io.opencelium.core.testsupport.InvokerRequests;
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
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each change that removes the result of the last test of a connector also ends its connector session: a change of the
 * values, also a new value of a protected or of a public item, a change of the TLS certificate check or of the proxy,
 * and a change of {@code timeoutSeconds}. After such a change, the read shows {@code session} with the status
 * {@code none} and {@code null} as {@code expiresAt}, the secret of the kept value is gone from the secret storage of
 * the tenant, and the next test sends the authentication step again. A kept value is not a kept credential: the tenant
 * admin, who is not the owner, changes a value with each kept credential and without a kept value. A change of only
 * the connector name or of only the description, and a share of the connector, keep the connector session: the read
 * still shows it, and the next test uses the kept value. The delete of 1 connector and the delete of a list delete the
 * secret of each kept value.
 * <p>
 * A connector session that counts as none still has its secret until core removes it: after a change of the invoker
 * and after the end of the lifetime, a delete, and after a change of the invoker also a change of the values, delete
 * the secret of the kept value.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}, which records each request in the order of arrival. A
 * second WireMock server on {@code 127.0.0.1} on another port is the new address of a change of the public value of
 * {@code url}. The invoker of the tests is {@link InvokerFiles#tokenDeskWithLifetime(String, String)}: its test
 * operation {@code getStatus} (<code>GET {url}/status</code>) needs the step item {@code accessToken} of the step
 * {@code login} (<code>POST {url}/oauth/token</code>), with the lifetime 3600 seconds unless a test names another. Each
 * connector has the URL of the external system as {@code url}, a protected value of {@code clientSecret}, the default
 * {@code timeoutSeconds} of 30, the TLS certificate check on, and the proxy {@code inherit}; the tenant has no global
 * proxy. The clock of the application is a {@link MutableClock} that stays at the start of each test unless a test
 * sets it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorSessionResetTest {

	private static final String TOKEN_FILE_NAME = "token-desk.xml";

	private static final String TOKEN_PATH = "/oauth/token";

	private static final String STATUS_PATH = "/status";

	/** The URL of the step {@code login} of the token desk. */
	private static final String LOGIN_URL = "{url}" + TOKEN_PATH;

	private static final Duration LIFETIME = Duration.ofSeconds(3600);

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String FIRST_ETAG = "\"1\"";

	/** The time limit of each connector of the tests: the default of the make. */
	private static final int DEFAULT_TIMEOUT_SECONDS = 30;

	/** A whole second near the real time: a session JWT of the tests must be valid by the real time too. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.SECONDS);

	private static final MutableClock CLOCK = new MutableClock(START);

	private static FakeExternalSystem externalSystem;

	/** The external system at the new address of a change of the public value of {@code url}. */
	private static FakeExternalSystem movedSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSessionResetTest.class, () -> dataDir);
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
	static void startTheExternalSystems() {
		externalSystem = new FakeExternalSystem();
		movedSystem = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystems() {
		externalSystem.close();
		movedSystem.close();
	}

	@BeforeEach
	void resetTheClockAndTheExternalSystems() {
		CLOCK.set(START);
		externalSystem.server().resetAll();
		movedSystem.server().resetAll();
	}

	/**
	 * The new public value of {@code url} is the URL of the second external system, and the change accepts its address,
	 * so the next test sends its requests there.
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(ValueChange.class)
	void readShowsNoSessionAndTheNextTestSendsTheStepAgainWhenTheOwnerChangesAValueOfAConnectorWithASession(
			ValueChange valueChange) {
		Connector connector = aConnectorWithASession(LIFETIME);
		FakeExternalSystem reached = switch (valueChange) {
			case PROTECTED_VALUE -> externalSystem;
			case PUBLIC_VALUE -> movedSystem;
		};
		String body = switch (valueChange) {
			case PROTECTED_VALUE -> "{\"values\": {\"clientSecret\": \"Secret-" + UUID.randomUUID() + "\"}}";
			case PUBLIC_VALUE -> "{\"values\": {\"url\": \"" + movedSystem.url() + "\"}, \"acceptAddresses\": true}";
		};

		MvcTestResult change = ConnectorRequests.changeValues(mvc, connector.owner().sessionJwt(), connector.key(),
				FIRST_ETAG, body);

		assertThat(change).as("the change of the values").hasStatusOk();
		assertSessionEnded("the change of the values", connector, reached);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(ResetChange.class)
	void readShowsNoSessionAndTheNextTestSendsTheStepAgainWhenTheOwnerMakesAnotherChangeThatResetsTheTestResult(
			ResetChange resetChange) {
		Connector connector = aConnectorWithASession(LIFETIME);
		String sessionJwt = connector.owner().sessionJwt();

		MvcTestResult change = switch (resetChange) {
			case TIMEOUT_SECONDS -> ConnectorRequests.changeFields(mvc, sessionJwt, connector.key(), FIRST_ETAG,
					"{\"timeoutSeconds\": 10}");
			case TLS_CERTIFICATE_CHECK -> ConnectorRequests.changeValues(mvc, sessionJwt, connector.key(), FIRST_ETAG,
					"{\"tlsCertificateCheck\": false}");
			case PROXY -> ConnectorRequests.changeValues(mvc, sessionJwt, connector.key(), FIRST_ETAG,
					"{\"proxy\": {\"mode\": \"none\"}}");
		};

		assertThat(change).as("the change of %s", resetChange).hasStatusOk();
		assertSessionEnded("the change of " + resetChange, connector, externalSystem);
	}

	/**
	 * The tenant admin is not the owner, so a change of a value must give each kept credential again: the new value of
	 * the protected item {@code clientSecret} gives the 1 kept credential. The kept token is not a kept credential, so
	 * the change needs no value for it.
	 */
	@Test
	void changeValuesNeedsNoKeptValueAndEndsTheSessionWhenTheTenantAdminGivesEachKeptCredentialAgain() {
		Connector connector = aConnectorWithASession(LIFETIME);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				connector.key(), FIRST_ETAG, "{\"values\": {\"clientSecret\": \"Secret-" + UUID.randomUUID() + "\"}}");

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertSessionEnded("the change of the tenant admin", connector, externalSystem);
	}

	/**
	 * After the change of the invoker, the connector session counts as none, but its secret stays until core removes
	 * it. The change of the values removes it.
	 */
	@Test
	void changeValuesDeletesTheSecretOfTheKeptValueWhenTheInvokerChangedAfterTheTest() {
		Connector connector = aConnectorWithASession(LIFETIME);
		changeTheDescriptionOfTheInvoker(connector);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, connector.owner().sessionJwt(), connector.key(),
				FIRST_ETAG, "{\"values\": {\"clientSecret\": \"Secret-" + UUID.randomUUID() + "\"}}");

		assertThat(change).as("the change of the values after the change of the invoker").hasStatusOk();
		assertSessionEnded("the change of the values after the change of the invoker", connector, externalSystem);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(FieldsChange.class)
	void readKeepsTheSessionAndTheNextTestUsesTheKeptTokenWhenTheOwnerChangesOnlyTheNameOrTheDescription(
			FieldsChange fieldsChange) {
		Connector connector = aConnectorWithASession(LIFETIME);
		String body = switch (fieldsChange) {
			case NAME -> "{\"name\": \"Token Renamed\"}";
			case DESCRIPTION -> "{\"description\": \"The token desk of the tests.\"}";
			case NAME_AND_DESCRIPTION_WITH_THE_SAME_TIMEOUT_SECONDS -> "{\"name\": \"Token Renamed\", "
					+ "\"description\": \"The token desk of the tests.\", "
					+ "\"timeoutSeconds\": " + DEFAULT_TIMEOUT_SECONDS + "}";
		};

		MvcTestResult change = ConnectorRequests.changeFields(mvc, connector.owner().sessionJwt(), connector.key(),
				FIRST_ETAG, body);

		assertThat(change).as("the change of the fields").hasStatusOk();
		assertSessionKept("the change of the fields", connector);
	}

	@Test
	void readKeepsTheSessionAndTheNextTestUsesTheKeptTokenWhenTheOwnerSharesTheConnector() {
		Connector connector = aConnectorWithASession(LIFETIME);

		MvcTestResult share = ConnectorRequests.share(mvc, connector.owner().sessionJwt(), connector.key(),
				InvokerRequests.shareWithEveryoneBody("view"));

		assertThat(share).as("the share with everyone at view").hasStatusOk();
		assertSessionKept("the share", connector);
	}

	@Test
	void deleteDeletesTheSecretOfTheKeptValueWhenTheOwnerDeletesAConnectorWithASession() {
		Connector connector = aConnectorWithASession(LIFETIME);

		MvcTestResult delete = ConnectorRequests.delete(mvc, connector.owner().sessionJwt(), connector.key());

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.doesNotContain(connector.keptSecretId());
	}

	/** After the change of the invoker, the connector session counts as none, but its secret stays until the delete. */
	@Test
	void deleteDeletesTheSecretOfTheKeptValueWhenTheInvokerChangedAfterTheTest() {
		Connector connector = aConnectorWithASession(LIFETIME);
		changeTheDescriptionOfTheInvoker(connector);
		assertNoSession("the read after the change of the invoker", sessionOf(read(connector)));

		MvcTestResult delete = ConnectorRequests.delete(mvc, connector.owner().sessionJwt(), connector.key());

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.doesNotContain(connector.keptSecretId());
	}

	/**
	 * The lifetime is 60 seconds, and the delete comes 61 seconds after the test, without another test: the kept value
	 * has ended, but its secret stays until the delete.
	 */
	@Test
	void deleteDeletesTheSecretOfTheKeptValueWhenTheLifetimeEndedBeforeTheDelete() {
		Connector connector = aConnectorWithASession(Duration.ofSeconds(60));
		CLOCK.set(START.plusSeconds(61));

		MvcTestResult delete = ConnectorRequests.delete(mvc, connector.owner().sessionJwt(), connector.key());

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.doesNotContain(connector.keptSecretId());
	}

	/** The owner has 2 connectors of 1 invoker, each with its own connector session. */
	@Test
	void deleteListDeletesTheSecretOfEachKeptValueWhenTheOwnerDeletesAListOfConnectorsWithASession() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = uploadTheInvoker(owner, LIFETIME);
		Connector first = aConnectorWithASession(owner, invokerKey, "Token Prod", LIFETIME);
		Connector second = aConnectorWithASession(owner, invokerKey, "Token Test", LIFETIME);
		assertThat(second.keptSecretId()).as("the secret of the kept value of the second connector")
			.isNotEqualTo(first.keptSecretId());

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, owner.sessionJwt(), first.key(), second.key());

		assertThat(delete).as("the delete of the list").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(secretIds()).as("the secrets of the tenant after the delete of the list")
			.doesNotContain(first.keptSecretId(), second.keptSecretId());
	}

	/**
	 * The read shows no connector session, the secret of the kept value is gone, and the next test sends the step again
	 * to the external system and uses its new token.
	 *
	 * @param reached the external system at the address of the connector after the change
	 */
	private void assertSessionEnded(String description, Connector connector, FakeExternalSystem reached) {
		assertNoSession("the read after " + description, sessionOf(read(connector)));
		assertThat(secretIds()).as("the secrets of the tenant after %s", description)
			.doesNotContain(connector.keptSecretId());
		String newToken = newToken();
		answerTheToken(reached, newToken);
		answerTheStatus(reached);
		MvcTestResult test = test(connector);
		assertOk("the test after " + description, test);
		assertThat(requestsAt(reached, TOKEN_PATH)).as("the token requests of the test after %s", description)
			.isEqualTo(1);
		assertThat(headersAt(reached, STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the test request after %s", description)
			.containsExactly("Bearer " + newToken);
	}

	/**
	 * The read shows the same connector session, the secret of the kept value is still there, and the next test sends
	 * no step and uses the kept token.
	 */
	private void assertSessionKept(String description, Connector connector) {
		assertActiveSession("the read after " + description, sessionOf(read(connector)), START.plus(LIFETIME));
		assertThat(secretIds()).as("the secrets of the tenant after %s", description)
			.contains(connector.keptSecretId());
		answerTheToken(externalSystem, newToken());
		MvcTestResult test = test(connector);
		assertOk("the test after " + description, test);
		assertThat(requestsAt(externalSystem, TOKEN_PATH)).as("the token requests of the test after %s", description)
			.isZero();
		assertThat(headersAt(externalSystem, STATUS_PATH, HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the test request after %s", description)
			.containsExactly("Bearer " + connector.token());
	}

	/**
	 * Changes the description of the invoker of the connector with a change of some parts, as its owner: the invoker
	 * gets a new revision number and keeps the URL of each request.
	 */
	private void changeTheDescriptionOfTheInvoker(Connector connector) {
		InvokerChanges.Read invoker = InvokerChanges.read(mvc, connector.owner(), connector.invokerKey());
		assertThat(InvokerRequests.patch(mvc, connector.owner().sessionJwt(), connector.invokerKey(), invoker.etag(),
				"{\"description\": \"The token desk of the tests.\"}"))
			.as("the change of the description of the invoker").hasStatusOk();
		assertThat(InvokerChanges.read(mvc, connector.owner(), connector.invokerKey()).etag())
			.as("the header ETag of the invoker after the change").isNotEqualTo(invoker.etag());
	}

	/** The token endpoint of the external system answers with the token. */
	private static void answerTheToken(FakeExternalSystem system, String token) {
		system.server().stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{\"access_token\": \"" + token + "\", \"token_type\": \"Bearer\"}")));
	}

	/** The test operation at the external system gets the status code 200 without a body. */
	private static void answerTheStatus(FakeExternalSystem system) {
		system.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
	}

	/** The number of requests to the path that the external system got since the last reset. */
	private static int requestsAt(FakeExternalSystem system, String path) {
		return system.server().findAll(anyRequestedFor(urlPathEqualTo(path))).size();
	}

	/** The value of the header in each request to the path at the external system, in the order of arrival. */
	private static List<String> headersAt(FakeExternalSystem system, String path, String name) {
		return system.server().findAll(anyRequestedFor(urlPathEqualTo(path))).stream()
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

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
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

	/** Uploads the invoker of the tests with the lifetime as the owner, and gives its invoker key. */
	private String uploadTheInvoker(LoggedInUser owner, Duration lifetime) {
		return InvokerChanges.upload(mvc, owner, TOKEN_FILE_NAME,
				InvokerFiles.tokenDeskWithLifetime(LOGIN_URL, String.valueOf(lifetime.toSeconds())));
	}

	/**
	 * {@link #aConnectorWithASession(LoggedInUser, String, String, Duration)} of a new owner with a new upload of the
	 * invoker with the lifetime.
	 */
	private Connector aConnectorWithASession(Duration lifetime) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		return aConnectorWithASession(owner, uploadTheInvoker(owner, lifetime), "Token Prod", lifetime);
	}

	/**
	 * A connector of the owner with the connector name, whose first test at {@link #START} kept its token: the test
	 * left exactly 1 new secret of the tenant, which holds the token, and the read shows the connector session until
	 * the end of the lifetime. The external system then has no record of the requests of that test, and it still
	 * answers with that token.
	 *
	 * @param lifetime the lifetime of the step item in the invoker
	 */
	private Connector aConnectorWithASession(LoggedInUser owner, String invokerKey, String name, Duration lifetime) {
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body(name, invokerKey, Map.of("url", externalSystem.url(), "clientSecret", "Secret-" + UUID.randomUUID()))
			.toString()));
		String token = newToken();
		answerTheToken(externalSystem, token);
		answerTheStatus(externalSystem);
		Set<String> secretsBefore = secretIds();
		Connector tested = new Connector(owner, invokerKey, key, token, null);
		assertOk("the first test", test(tested));
		Set<String> kept = new HashSet<>(secretIds());
		kept.removeAll(secretsBefore);
		assertThat(kept).as("the new secrets of the tenant after the first test").hasSize(1);
		String keptSecretId = kept.iterator().next();
		assertThat(readSecret(keptSecretId)).as("the kept value of the first test").isEqualTo(token);
		assertActiveSession("the read after the first test", sessionOf(read(tested)), START.plus(lifetime));
		externalSystem.server().resetRequests();
		return new Connector(owner, invokerKey, key, token, keptSecretId);
	}

	/** A change of the values of a connector that changes 1 value. */
	enum ValueChange {

		/** A new value of the protected item {@code clientSecret}. */
		PROTECTED_VALUE,

		/** A new value of the public item {@code url}, the second external system, with {@code acceptAddresses}. */
		PUBLIC_VALUE

	}

	/** A change other than a new value that removes the result of the last test. */
	enum ResetChange {

		/** A change of the fields with a new {@code timeoutSeconds}. */
		TIMEOUT_SECONDS,

		/** A change of the values that turns the TLS certificate check off. */
		TLS_CERTIFICATE_CHECK,

		/** A change of the values that changes the proxy from {@code inherit} to {@code none}. */
		PROXY

	}

	/** A change of the fields of a connector that changes neither {@code timeoutSeconds} nor a value. */
	enum FieldsChange {

		/** A new connector name only. */
		NAME,

		/** A new description only. */
		DESCRIPTION,

		/** A new connector name and a new description, with the {@code timeoutSeconds} that the connector has. */
		NAME_AND_DESCRIPTION_WITH_THE_SAME_TIMEOUT_SECONDS

	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner        the logged-in owner of the connector and of its invoker
	 * @param invokerKey   the invoker key
	 * @param key          the connector key
	 * @param token        the token that the first test kept
	 * @param keptSecretId the ID of the secret of the kept token; {@code null} before the first test
	 */
	private record Connector(LoggedInUser owner, String invokerKey, String key, String token, String keptSecretId) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

}
