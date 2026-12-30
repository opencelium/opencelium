package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The test of a connector needs the access level {@code execute} on the connector, and no access level on its invoker.
 * Each higher access level contains {@code execute}, and the tenant admin has {@code admin} on each connector of the
 * tenant. A sender with {@code view} gets the status code 403 with {@code access-denied}. A sender without an access
 * level gets 404 with {@code connector-not-found}, the same response as for an unknown connector key. Core examines the
 * access first: the 2 refusals come before the 409 of an invoker without a test operation, and a refused test sends no
 * request and keeps the stored result.
 * <p>
 * A test sends the stored credentials, so core reads the sender from the database. A locked sender gets 403 with
 * {@code access-denied}, also as the owner, and a deleted sender gets 401.
 * <p>
 * A test gives each ACL entry through the share endpoint of the connector. The OpenCelium users of the tests have no
 * role, and the default admin of the setup is the tenant admin. The external system is a WireMock server on
 * {@code 127.0.0.1} that answers the test operation with 200. The invoker of the tests is
 * {@link InvokerFiles#statusDesk}, and its test operation is <code>GET {url}/status</code>; each connector has the URL
 * of the external system as its value of {@code url}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorTestAccessTest {

	private static final String STATUS_FILE_NAME = "status-desk.xml";

	private static final String STATUS_PATH = "/status";

	private static final String NOT_FOUND_CODE = "connector-not-found";

	private static final String ACCESS_DENIED_CODE = "access-denied";

	private static final String TEST_URL = "{url}" + STATUS_PATH;

	private static final SecureRandom RANDOM = new SecureRandom();

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestAccessTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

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

	/** The external system answers the test operation with 200 and has no record of a request. */
	@BeforeEach
	void answerTheTestOperationWith200() {
		externalSystem.server().resetAll();
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
	}

	@Test
	void connectorTestGivesAccessDeniedAndSendsNoRequestAndKeepsTheResultWhenTheEntryOfTheSenderIsView() {
		Connector connector = aConnectorTestedByItsOwner();
		LoggedInUser ben = logInANewUser();
		assertShared(connector, ben, "view");
		Map<String, Object> before = testFieldOf(connector);

		MvcTestResult test = ConnectorRequests.test(mvc, ben.sessionJwt(), connector.key());

		LoginRequests.assertProblem(test, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertNoRequest();
		assertThat(testFieldOf(connector)).as("the field test of the read of the owner after the refused test")
			.isEqualTo(before);
	}

	/** The sender has no access level on the invoker of the connector. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "execute", "edit", "delete", "admin" })
	void connectorTestGivesTheResultOkWhenTheEntryOfTheSenderIsExecuteOrHigherAndTheSenderHasNoAccessToTheInvoker(
			String level) {
		Connector connector = aConnectorOfANewOwner(true);
		LoggedInUser ben = logInANewUser();
		assertShared(connector, ben, level);
		LoginRequests.assertProblem(InvokerRequests.read(mvc, ben.sessionJwt(), connector.invokerKey()),
				HttpStatus.NOT_FOUND, "invoker-not-found");

		MvcTestResult test = ConnectorRequests.test(mvc, ben.sessionJwt(), connector.key());

		assertThat(test).as("the test of the user with the entry %s", level).hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
		assertThat(test).bodyJson().extractingPath("$.statusCode").isEqualTo(200);
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.hasSize(1);
		assertThat(JsonPath.<String>read(readOfTheOwner(connector), "$.test.status"))
			.as("the status in the read of the owner").isEqualTo("ok");
	}

	@Test
	void connectorTestGivesTheResultOkWhenTheSenderIsTheTenantAdmin() {
		Connector connector = aConnectorOfANewOwner(true);

		MvcTestResult test = ConnectorRequests.test(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				connector.key());

		assertThat(test).as("the test of the tenant admin").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
		assertThat(test).bodyJson().extractingPath("$.statusCode").isEqualTo(200);
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.hasSize(1);
	}

	/** The connector has an ACL entry for another OpenCelium user, and none for the sender. */
	@Test
	void connectorTestGivesConnectorNotFoundAsForAnUnknownKeyAndSendsNoRequestWhenTheSenderHasNoAccessLevel() {
		Connector connector = aConnectorTestedByItsOwner();
		assertShared(connector, logInANewUser(), "execute");
		LoggedInUser ben = logInANewUser();
		Map<String, Object> before = testFieldOf(connector);

		MvcTestResult test = ConnectorRequests.test(mvc, ben.sessionJwt(), connector.key());
		MvcTestResult unknown = ConnectorRequests.test(mvc, ben.sessionJwt(), unknownKey());

		LoginRequests.assertProblem(test, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		LoginRequests.assertProblem(unknown, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertNoRequest();
		assertThat(testFieldOf(connector)).as("the field test of the read of the owner after the refused test")
			.isEqualTo(before);
	}

	@Test
	void connectorTestGivesAccessDeniedBeforeNoTestOperationWhenTheEntryOfTheSenderIsViewAndTheInvokerHasNoTestOperation() {
		Connector connector = aConnectorOfANewOwner(false);
		LoggedInUser ben = logInANewUser();
		assertShared(connector, ben, "view");

		MvcTestResult test = ConnectorRequests.test(mvc, ben.sessionJwt(), connector.key());

		LoginRequests.assertProblem(test, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
	}

	@Test
	void connectorTestGivesConnectorNotFoundBeforeNoTestOperationWhenTheSenderHasNoAccessLevelAndTheInvokerHasNoTestOperation() {
		Connector connector = aConnectorOfANewOwner(false);
		LoggedInUser ben = logInANewUser();

		MvcTestResult test = ConnectorRequests.test(mvc, ben.sessionJwt(), connector.key());

		LoginRequests.assertProblem(test, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
	}

	@ParameterizedTest(name = "the sender is the owner: {0}")
	@ValueSource(booleans = { true, false })
	void connectorTestGivesAccessDeniedAndSendsNoRequestAndKeepsTheResultWhenTheSenderIsLocked(boolean byTheOwner) {
		Connector connector = aConnectorTestedByItsOwner();
		LoggedInUser sender = byTheOwner ? connector.owner() : logInANewUser();
		if (!byTheOwner) {
			assertShared(connector, sender, "execute");
		}
		Map<String, Object> before = testFieldOf(connector);
		changeAsTheDefaultAdmin(sender, "{\"locked\": true}");

		MvcTestResult test = ConnectorRequests.test(mvc, sender.sessionJwt(), connector.key());

		LoginRequests.assertProblem(test, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertNoRequest();
		changeAsTheDefaultAdmin(sender, "{\"locked\": false}");
		assertThat(testFieldOf(connector)).as("the field test after the refused test").isEqualTo(before);
		assertThat(ConnectorRequests.test(mvc, sender.sessionJwt(), connector.key())).as("the test after the unlock")
			.hasStatusOk();
	}

	@Test
	void connectorTestGivesAccessDeniedBeforeNoTestOperationWhenTheOwnerIsLockedAndTheInvokerHasNoTestOperation() {
		Connector connector = aConnectorOfANewOwner(false);
		changeAsTheDefaultAdmin(connector.owner(), "{\"locked\": true}");

		MvcTestResult test = ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());

		LoginRequests.assertProblem(test, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
	}

	/** Core refuses the locked sender before it looks for the key, so the answer does not show that the key exists. */
	@Test
	void connectorTestGivesAccessDeniedWhenTheLockedSenderHasNoAccessLevel() {
		Connector connector = aConnectorOfANewOwner(true);
		LoggedInUser ben = logInANewUser();
		changeAsTheDefaultAdmin(ben, "{\"locked\": true}");

		LoginRequests.assertProblem(ConnectorRequests.test(mvc, ben.sessionJwt(), connector.key()),
				HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
	}

	/** The session JWT of the sender keeps the role {@code ADMIN}, and the sender has no ACL entry. */
	@Test
	void connectorTestGivesAccessDeniedAndSendsNoRequestWhenTheTenantAdminLostTheRoleAfterItsLogin() {
		Connector connector = aConnectorOfANewOwner(true);
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		changeAsTheDefaultAdmin(admin, "{\"roles\": [\"MEMBER\"]}");

		LoginRequests.assertProblem(ConnectorRequests.test(mvc, admin.sessionJwt(), connector.key()),
				HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertNoRequest();
	}

	@Test
	void connectorTestGivesStatus401WithoutABodyAndSendsNoRequestWhenTheTenantAdminWasDeletedAfterItsLogin() {
		Connector connector = aConnectorOfANewOwner(true);
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), admin.userId()))
			.as("the delete of the tenant admin").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult test = ConnectorRequests.test(mvc, admin.sessionJwt(), connector.key());

		assertThat(test).hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertNoRequest();
	}

	private void changeAsTheDefaultAdmin(LoggedInUser user, String change) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), change))
			.as("the change of the OpenCelium user").hasStatusOk();
	}

	/** The external system got no request. */
	private static void assertNoRequest() {
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.isEmpty();
	}

	/** The owner gives the OpenCelium user the access level on the connector with a share that must succeed. */
	private void assertShared(Connector connector, LoggedInUser user, String level) {
		assertThat(ConnectorRequests.share(mvc, connector.owner().sessionJwt(), connector.key(),
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share of the connector with the level %s", level).hasStatusOk();
	}

	/** The field {@code test} of the read of the owner. */
	private Map<String, Object> testFieldOf(Connector connector) {
		return JsonPath.read(readOfTheOwner(connector), "$.test");
	}

	/**
	 * A connector of a new owner with the result {@code ok} of a test of the owner, and an external system without a
	 * record of the request of that test.
	 */
	private Connector aConnectorTestedByItsOwner() {
		Connector connector = aConnectorOfANewOwner(true);
		MvcTestResult test = ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
		assertThat(test).as("the test of the owner").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
		externalSystem.server().resetRequests();
		return connector;
	}

	/** The body of the read of the connector by its owner, which must succeed. */
	private String readOfTheOwner(Connector connector) {
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		assertThat(read).as("the read of the owner").hasStatusOk();
		return LoginRequests.bodyOf(read);
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker, and its connector {@code Status Prod} with the URL of
	 * the external system as {@code url}.
	 *
	 * @param testOperation {@code true} for an invoker with the test operation; {@code false} for one without
	 */
	private Connector aConnectorOfANewOwner(boolean testOperation) {
		LoggedInUser owner = logInANewUser();
		String invokerKey = InvokerChanges.upload(mvc, owner, STATUS_FILE_NAME,
				InvokerFiles.statusDesk(TEST_URL, testOperation, ""));
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Status Prod", invokerKey, Map.of("url", externalSystem.url(), "apiKey", "Key-" + UUID.randomUUID()))
			.toString()));
		return new Connector(owner, invokerKey, key);
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** A connector key of the form of core that no connector has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner      the logged-in owner of the connector and of its invoker
	 * @param invokerKey the invoker key
	 * @param key        the connector key
	 */
	private record Connector(LoggedInUser owner, String invokerKey, String key) {

	}

}
