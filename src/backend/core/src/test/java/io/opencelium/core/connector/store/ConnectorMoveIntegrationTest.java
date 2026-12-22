package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.InvokerRequests.ListedAccess;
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
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The delete of an OpenCelium user with {@code DELETE /api/users/{id}} gives each connector of that OpenCelium user to
 * the new owner: the OpenCelium user of the query parameter {@code newOwner}, or the sender of the delete without it.
 * The new owner lists each moved connector with its own username as the owner and the access level {@code admin}, and
 * reads it with the content, the result of the last test, the connector session and the ACL entries that it had. The
 * move removes an ACL entry for the new owner, because the owner has {@code admin} without it. The new owner gets no
 * access level on the invoker of a moved connector.
 * <p>
 * The new owner did not give the kept credentials of a moved connector, so the rule for an OpenCelium user who is not
 * the owner applies to it: a change of a value, the end of the TLS certificate check, another proxy and a new accepted
 * address must give each kept credential again. Without them, core keeps nothing, and the response is 400 with
 * {@code invalid-connector} and the problem code {@code kept-credential} for each kept credential. A change of the
 * values that gives each kept credential, as a text or as {@code null}, ends this: the next change of the new owner
 * needs none. A change that gives none, because it changes no value, does not end it. The rule applies to the moved
 * connectors only: the new owner changes a connector that it made itself without a kept credential.
 * <p>
 * When the new owner has a connector with the name of a moved connector already, also in another case, the moved
 * connector gets the name with {@code _} and the lowest free number, and its revision number goes up by 1. A moved
 * connector that keeps its name keeps its revision number. The connector of the new owner keeps its name and its
 * revision number.
 * <p>
 * After the delete no connector of the tenant holds an ACL entry for the deleted OpenCelium user, also a connector of
 * another owner. The ACL entry for each OpenCelium user and the ACL entry of another OpenCelium user stay. The read of
 * the ACL entries shows no entry of an OpenCelium user that the tenant does not hold, so the test reads the stored
 * entries with the plain template to find an entry for the deleted OpenCelium user.
 * <p>
 * Each case stores and logs in its own OpenCelium users: a tenant admin as the sender, the OpenCelium user that the
 * admin deletes, the new owner and the other owners. The invoker of most cases is
 * {@link InvokerFiles#connectorExample()}, with the protected items {@code apiKey}, required, and {@code $secret}, and
 * the public item {@code team}. The cases with a connector test use
 * {@link InvokerFiles#tokenDeskWithLifetime(String, String)} and a WireMock server as the external system, so that the
 * connector has a result of a test and a connector session with 1 kept token.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorMoveIntegrationTest {

	private static final String CONNECTORS = "connectors";

	private static final String CONNECTOR_FILE_NAME = "connector-desk.xml";

	/** The connector name of the moved connectors of the name cases. */
	private static final String GITHUB = "GitHub";

	private static final String TOKEN_PROD = "Token Prod";

	private static final String TOKEN_PATH = "/oauth/token";

	private static final String STATUS_PATH = "/status";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String THIRD_ETAG = "\"3\"";

	private static final String VIEW = "view";

	private static final String EXECUTE = "execute";

	private static final String EDIT = "edit";

	private static final String ADMIN = "admin";

	/** The item errors of a change without the 2 kept credentials; the invoker lists apiKey before $secret. */
	private static final String BOTH_KEPT_CREDENTIALS = "[{\"item\": \"apiKey\", \"problem\": \"kept-credential\"},"
			+ " {\"item\": \"$secret\", \"problem\": \"kept-credential\"}]";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorMoveIntegrationTest.class, () -> dataDir);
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

	@BeforeEach
	void resetTheExternalSystem() {
		externalSystem.server().resetAll();
	}

	@Test
	void deleteGivesEachConnectorOfTheUserToTheNewOwnerWhenAnAdminDeletesTheUserWithANewOwner() {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		LoggedInUser carl = logInANewUser();
		String prod = make(ben, "Desk Prod");
		String stage = make(ben, "Desk Stage");

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		ListedAccess ownedByCarl = new ListedAccess(usernameOf(carl), ADMIN);
		assertThat(InvokerRequests.listedAccessOf(ConnectorRequests.list(mvc, carl.sessionJwt())))
			.as("the owner and the access level of the moved connectors in the list of the new owner")
			.containsEntry(prod, ownedByCarl)
			.containsEntry(stage, ownedByCarl);
		assertThat(JsonPath.<String>read(read(carl, prod).body(), "$.owner"))
			.as("the owner in the read of a moved connector by the new owner")
			.isEqualTo(usernameOf(carl));
	}

	@Test
	void deleteGivesEachConnectorOfTheUserToTheSenderWhenAnAdminDeletesTheUserWithoutANewOwner() throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		String key = make(ben, "Desk Prod");

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		String adminName = usernameOf(admin);
		assertThat(InvokerRequests.listedAccessOf(ConnectorRequests.list(mvc, admin.sessionJwt())))
			.as("the item of the moved connector in the list of the sender")
			.containsEntry(key, new ListedAccess(adminName, ADMIN));
		assertAccess(admin, key, accessJson(adminName));
	}

	/** The removal of the entry changes no content, so the moved connector keeps the revision number 1 of its make. */
	@Test
	void deleteRemovesTheEntryOfTheNewOwnerAndKeepsTheOtherEntryOfTheMovedConnectorWhenTheNewOwnerHasAnEntry()
			throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		LoggedInUser carl = logInANewUser();
		LoggedInUser dora = logInANewUser();
		String key = make(ben, "Desk Prod");
		assertShared(ben.user(), key, usernameOf(carl), EDIT);
		assertShared(ben.user(), key, usernameOf(dora), EXECUTE);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertAccess(carl, key, accessJson(usernameOf(carl), entry(usernameOf(dora), EXECUTE)));
		assertThat(storedEntryUserIds(key)).as("the user IDs of the stored ACL entries of the moved connector")
			.containsExactly(dora.userId());
		assertThat(read(carl, key).etag()).as("the header ETag of the moved connector").isEqualTo(FIRST_ETAG);
	}

	/** The invoker moves with the connector and keeps its name, so the result of the test and the session count. */
	@Test
	void deleteKeepsTheContentTheTestResultAndTheConnectorSessionWhenAnAdminDeletesTheUserWithANewOwner()
			throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String key = makeATestedTokenConnector(ben, newToken());
		Read before = read(ben, key);
		assertTestedWithASession(before);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		Read after = read(carl, key);
		JSONAssert.assertEquals("the read of the moved connector",
				with(before.body(), Map.of("owner", usernameOf(carl))), after.body(), JSONCompareMode.STRICT);
		assertThat(after.etag()).as("the header ETag of the moved connector").isEqualTo(before.etag());
	}

	/**
	 * The external system gives another token to a new authentication step, so the test request of the new owner shows
	 * the token that it used: the kept token of the test before the move.
	 */
	@Test
	void connectorTestOfTheNewOwnerSendsNoStepAndUsesTheKeptTokenWhenTheConnectorMovedWithItsConnectorSession() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String token = newToken();
		String key = makeATestedTokenConnector(ben, token);
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));
		answerTheToken(newToken());

		MvcTestResult test = ConnectorRequests.test(mvc, carl.sessionJwt(), key);

		assertTestOk("the test of the new owner", test);
		assertThat(externalSystem.server().findAll(anyRequestedFor(urlPathEqualTo(TOKEN_PATH))))
			.as("the token requests of the 2 tests").hasSize(1);
		assertThat(externalSystem.server().findAll(anyRequestedFor(urlPathEqualTo(STATUS_PATH))))
			.extracting(request -> request.getHeader(HttpHeaders.AUTHORIZATION))
			.as("the header Authorization of the 2 test requests")
			.containsExactly("Bearer " + token, "Bearer " + token);
	}

	/**
	 * A third OpenCelium user owns the invoker and shares it with the deleted OpenCelium user only. The new owner
	 * changes the fields of the moved connector, which needs no access to the invoker, and not its values.
	 */
	@Test
	void deleteGivesTheNewOwnerNoAccessToTheInvokerOfTheMovedConnectorWhenAnotherUserOwnsTheInvoker() {
		LoggedInUser admin = logInANewAdmin();
		Owner dora = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		assertThat(InvokerRequests.share(mvc, dora.sessionJwt(), dora.invokerKey(),
				InvokerRequests.shareBody(usernameOf(ben), VIEW)))
			.as("the share of the invoker").hasStatusOk();
		String key = make(new Owner(ben, dora.invokerKey()), "Desk Prod");

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(JsonPath.<String>read(read(carl, key).body(), "$.owner")).as("the owner of the moved connector")
			.isEqualTo(usernameOf(carl));
		LoginRequests.assertProblem(InvokerRequests.read(mvc, carl.sessionJwt(), dora.invokerKey()),
				HttpStatus.NOT_FOUND, "invoker-not-found");
		MvcTestResult values = ConnectorRequests.changeValues(mvc, carl.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red", "apiKey", secretValue(), "$secret", secretValue()));
		LoginRequests.assertProblem(values, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(values), "$.keys")).as("the invoker keys")
			.containsExactly(dora.invokerKey());
		assertThat(ConnectorRequests.changeFields(mvc, carl.sessionJwt(), key, FIRST_ETAG, nameBody("Desk Stage")))
			.as("the change of the fields by the new owner").hasStatusOk();
	}

	@Test
	void changeValuesGivesInvalidConnectorNamingEachKeptCredentialAndKeepsNothingWhenTheNewOwnerChangesAPublicValueWithoutThem()
			throws JSONException {
		Moved moved = aMovedConnector();
		Read before = read(moved.newOwner(), moved.key());

		MvcTestResult change = ConnectorRequests.changeValues(mvc, moved.newOwner().sessionJwt(), moved.key(),
				before.etag(), valuesBody("team", "red"));

		assertItemErrors(change, BOTH_KEPT_CREDENTIALS);
		assertUnchanged(moved, before);
	}

	/**
	 * Each change changes no value and makes a kept credential reach more than before. The invoker got another host
	 * before the move, so that {@code acceptAddresses} gives a new accepted address.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThatReachMore")
	void changeValuesGivesInvalidConnectorNamingEachKeptCredentialAndKeepsNothingWhenTheNewOwnerMakesAKeptCredentialReachMoreWithoutThem(
			String form, String body) throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		LoggedInUser carl = logInANewUser();
		String key = make(ben, "Desk Prod");
		changeTheHostOfTheInvoker(ben);
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));
		Moved moved = new Moved(admin, carl, key);
		Read before = read(carl, key);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, carl.sessionJwt(), key, before.etag(), body);

		assertItemErrors(change, BOTH_KEPT_CREDENTIALS);
		assertUnchanged(moved, before);
	}

	static Stream<Arguments> changesThatReachMore() {
		return Stream.of(arguments("the TLS certificate check off", "{\"tlsCertificateCheck\": false}"),
				arguments("another proxy",
						"{\"proxy\": {\"mode\": \"own\", \"url\": \"http://proxy.example.com:3128\"}}"),
				arguments("a new accepted address", "{\"acceptAddresses\": true}"));
	}

	@Test
	void changeValuesNeedsNoKeptCredentialWhenAnEarlierChangeOfTheNewOwnerGaveEachOne() {
		Moved moved = aMovedConnector();
		LoggedInUser carl = moved.newOwner();

		MvcTestResult first = ConnectorRequests.changeValues(mvc, carl.sessionJwt(), moved.key(), FIRST_ETAG,
				valuesBody("team", "red", "apiKey", secretValue(), "$secret", null));
		MvcTestResult second = ConnectorRequests.changeValues(mvc, carl.sessionJwt(), moved.key(), SECOND_ETAG,
				valuesBody("team", "green"));

		assertThat(first).as("the change of the new owner with each kept credential").hasStatusOk();
		assertThat(second).as("the next change of the new owner without a kept credential").hasStatusOk();
		Read after = read(carl, moved.key());
		assertThat(JsonPath.<String>read(after.body(), "$.values.team")).as("the value of team").isEqualTo("green");
		assertThat(after.etag()).as("the header ETag after the 2 changes").isEqualTo(THIRD_ETAG);
	}

	/** A change of the name and a change of the values that changes no value need no kept credential, and give none. */
	@Test
	void changeValuesStillNeedsEachKeptCredentialWhenTheEarlierChangesOfTheNewOwnerGaveNone() throws JSONException {
		Moved moved = aMovedConnector();
		LoggedInUser carl = moved.newOwner();
		assertThat(ConnectorRequests.changeFields(mvc, carl.sessionJwt(), moved.key(), FIRST_ETAG,
				nameBody("Desk Stage")))
			.as("the change of the name").hasStatusOk();
		assertThat(ConnectorRequests.changeValues(mvc, carl.sessionJwt(), moved.key(), SECOND_ETAG,
				valuesBody("team", "blue")))
			.as("the change that gives the stored text of team").hasStatusOk();
		Read before = read(carl, moved.key());

		MvcTestResult change = ConnectorRequests.changeValues(mvc, carl.sessionJwt(), moved.key(), THIRD_ETAG,
				valuesBody("team", "red"));

		assertItemErrors(change, BOTH_KEPT_CREDENTIALS);
		assertUnchanged(moved, before);
	}

	/** The new owner has a connector of its own, and the connector of the deleted OpenCelium user moves to it. */
	@Test
	void changeValuesNeedsNoKeptCredentialWhenTheNewOwnerChangesAConnectorThatDidNotMove() throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		Owner carl = anOwnerWithTheConnectorInvoker();
		String ownKey = make(carl, "Desk Own");
		String movedKey = make(ben, "Desk Prod");
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));
		assertThat(JsonPath.<String>read(read(carl.user(), movedKey).body(), "$.owner"))
			.as("the owner of the moved connector").isEqualTo(usernameOf(carl.user()));

		MvcTestResult ofTheMoved = ConnectorRequests.changeValues(mvc, carl.sessionJwt(), movedKey, FIRST_ETAG,
				valuesBody("team", "red"));
		MvcTestResult ofTheOwn = ConnectorRequests.changeValues(mvc, carl.sessionJwt(), ownKey, FIRST_ETAG,
				valuesBody("team", "red"));

		assertItemErrors(ofTheMoved, BOTH_KEPT_CREDENTIALS);
		assertThat(ofTheOwn).as("the change of the connector that did not move").hasStatusOk();
		assertThat(JsonPath.<String>read(read(carl.user(), ownKey).body(), "$.values.team"))
			.as("the value of team of the connector that did not move").isEqualTo("red");
	}

	/** The kept credentials of the connector are then those of the tenant admin, and not those of the deleted user. */
	@Test
	void changeValuesNeedsNoKeptCredentialFromTheNewOwnerWhenTheTenantAdminGaveEachOneAfterTheMove() {
		Moved moved = aMovedConnector();

		MvcTestResult ofTheAdmin = ConnectorRequests.changeValues(mvc, moved.admin().sessionJwt(), moved.key(),
				FIRST_ETAG, valuesBody("team", "red", "apiKey", secretValue(), "$secret", secretValue()));
		MvcTestResult ofTheNewOwner = ConnectorRequests.changeValues(mvc, moved.newOwner().sessionJwt(), moved.key(),
				SECOND_ETAG, valuesBody("team", "green"));

		assertThat(ofTheAdmin).as("the change of the tenant admin with each kept credential").hasStatusOk();
		assertThat(ofTheNewOwner).as("the change of the new owner without a kept credential").hasStatusOk();
	}

	@Test
	void deleteRemovesTheEntriesOfTheUserFromTheConnectorsOfOtherOwnersWhenOtherOwnersShareWithTheUser() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		Owner carl = anOwnerWithTheConnectorInvoker();
		Owner dora = anOwnerWithTheConnectorInvoker();
		String carlsKey = make(carl, "Desk Prod");
		String dorasKey = make(dora, "Desk Prod");
		String benName = usernameOf(ben);
		assertShared(carl.user(), carlsKey, benName, EXECUTE);
		assertShared(dora.user(), dorasKey, benName, ADMIN);
		assertThat(storedEntryUserIds(carlsKey)).as("the user IDs of the stored ACL entries before the delete")
			.contains(ben.userId());

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		assertThat(storedEntryUserIds(carlsKey))
			.as("the user IDs of the stored ACL entries of a connector of another owner")
			.doesNotContain(ben.userId());
		assertThat(storedEntryUserIds(dorasKey))
			.as("the user IDs of the stored ACL entries of a connector of a third owner")
			.doesNotContain(ben.userId());
	}

	/**
	 * The read of the ACL entries shows no entry of the deleted OpenCelium user with or without the removal, so the
	 * stored entries show the removal. The removal changes no content, so the connector keeps the revision number 1 of
	 * its make.
	 */
	@Test
	void deleteRemovesTheEntryOfTheUserAndKeepsTheOtherEntriesWhenTheConnectorHasEntriesForTheUserEveryoneAndAnotherUser()
			throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		Owner carl = anOwnerWithTheConnectorInvoker();
		LoggedInUser dora = logInANewUser();
		String key = make(carl, "Desk Prod");
		assertShared(carl.user(), key, usernameOf(ben), EDIT);
		assertThat(ConnectorRequests.share(mvc, carl.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody(VIEW)))
			.as("the share with everyone").hasStatusOk();
		assertShared(carl.user(), key, usernameOf(dora), EXECUTE);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		assertThat(storedEntryUserIds(key)).as("the user IDs of the stored ACL entries after the delete")
			.containsExactlyInAnyOrder(null, dora.userId());
		assertAccess(carl.user(), key,
				accessJson(usernameOf(carl.user()), everyoneEntry(VIEW), entry(usernameOf(dora), EXECUTE)));
		assertThat(read(carl.user(), key).etag()).as("the header ETag of the connector after the delete")
			.isEqualTo(FIRST_ETAG);
	}

	@Test
	void deleteGivesTheMovedConnectorTheNameWithTwoWhenTheNewOwnerHasAConnectorWithItsName() {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		Owner carl = anOwnerWithTheConnectorInvoker();
		String carlsKey = make(carl, GITHUB);
		String bensKey = make(ben, GITHUB);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(namesInTheListOf(carl)).as("the connector names in the list of the new owner")
			.containsEntry(carlsKey, GITHUB)
			.containsEntry(bensKey, GITHUB + "_2");
		assertThat(JsonPath.<String>read(read(carl.user(), bensKey).body(), "$.name"))
			.as("the connector name in the read of the moved connector").isEqualTo(GITHUB + "_2");
		assertThat(read(carl.user(), carlsKey).etag())
			.as("the header ETag of the connector of the new owner with the name").isEqualTo(FIRST_ETAG);
	}

	@Test
	void deleteGivesTheMovedConnectorTheNameWithThreeWhenTheNewOwnerHasItsNameAndItsNameWithTwo() {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		Owner carl = anOwnerWithTheConnectorInvoker();
		make(carl, GITHUB);
		make(carl, GITHUB + "_2");
		String key = make(ben, GITHUB);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(namesInTheListOf(carl)).as("the connector names in the list of the new owner")
			.containsEntry(key, GITHUB + "_3");
	}

	/** The connector names of 1 owner differ without a regard to the case, the same as at a make. */
	@Test
	void deleteGivesTheMovedConnectorTheNameWithTwoWhenTheNewOwnerHasItsNameInAnotherCase() {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		Owner carl = anOwnerWithTheConnectorInvoker();
		make(carl, "github");
		String key = make(ben, GITHUB);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(namesInTheListOf(carl)).as("the connector names in the list of the new owner")
			.containsEntry(key, GITHUB + "_2");
	}

	/**
	 * The connector with the free name moves first and keeps its name and its revision number, so only the other
	 * connector gets a new name: the name with the lowest number that is free after the first move.
	 */
	@Test
	void deleteKeepsTheFreeNameAndGivesTheOtherConnectorTheNextNumberWhenTheUserHasTheNameAndTheNameWithTwo() {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		Owner carl = anOwnerWithTheConnectorInvoker();
		String carlsKey = make(carl, GITHUB);
		String bensKey = make(ben, GITHUB);
		String bensNumberedKey = make(ben, GITHUB + "_2");

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(namesInTheListOf(carl)).as("the connector names in the list of the new owner")
			.containsEntry(carlsKey, GITHUB)
			.containsEntry(bensNumberedKey, GITHUB + "_2")
			.containsEntry(bensKey, GITHUB + "_3");
		assertThat(read(carl.user(), bensNumberedKey).etag())
			.as("the header ETag of the moved connector that keeps its name").isEqualTo(FIRST_ETAG);
		assertThat(read(carl.user(), bensKey).etag())
			.as("the header ETag of the moved connector with the new name").isEqualTo(SECOND_ETAG);
	}

	/**
	 * The moved connector has the revision number 2 before the move, after 1 change of its description, so that the
	 * next number is 3 and not the number of a new connector. A new name is no reason to lose the result of the test
	 * or the connector session.
	 */
	@Test
	void deleteAddsOneToTheRevisionNumberAndKeepsEachOtherFieldWhenTheMoveGivesTheConnectorANewName()
			throws JSONException {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser ben = logInANewUser();
		Owner carl = anOwnerWithTheConnectorInvoker();
		make(carl, TOKEN_PROD);
		String key = makeATestedTokenConnector(ben, newToken());
		assertDescriptionChanged(ben, key);
		Read before = read(ben, key);
		assertTestedWithASession(before);
		assertThat(before.etag()).as("the header ETag before the delete").isEqualTo(SECOND_ETAG);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		Read after = read(carl.user(), key);
		assertThat(after.etag()).as("the header ETag of the moved connector with the new name").isEqualTo(THIRD_ETAG);
		JSONAssert.assertEquals("the read of the moved connector with the new name",
				with(before.body(), Map.of("owner", usernameOf(carl.user()), "name", TOKEN_PROD + "_2")), after.body(),
				JSONCompareMode.STRICT);
	}

	/** The moved connector has the revision number 2 before the move, so that a reset to 1 does not pass. */
	@Test
	void deleteKeepsTheNameAndTheRevisionNumberOfTheMovedConnectorWhenTheNewOwnerHasNoConnectorWithItsName() {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		LoggedInUser carl = logInANewUser();
		String key = make(ben, GITHUB);
		assertDescriptionChanged(ben.user(), key);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		Read after = read(carl, key);
		assertThat(after.etag()).as("the header ETag of the moved connector").isEqualTo(SECOND_ETAG);
		assertThat(JsonPath.<String>read(after.body(), "$.name")).as("the name of the moved connector")
			.isEqualTo(GITHUB);
	}

	private static void assertDeleted(MvcTestResult delete) {
		assertThat(delete).as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
	}

	/** A share of the connector with the username, which must succeed. */
	private void assertShared(LoggedInUser sender, String key, String username, String level) {
		assertThat(ConnectorRequests.share(mvc, sender.sessionJwt(), key, InvokerRequests.shareBody(username, level)))
			.as("the share with %s at %s", username, level)
			.hasStatusOk();
	}

	/** A change of the description of a connector with the revision number 1, which gives it the number 2. */
	private void assertDescriptionChanged(LoggedInUser owner, String key) {
		assertThat(ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{\"description\": \"The desk of the team\"}"))
			.as("the change of the description").hasStatusOk();
	}

	/**
	 * The read of the owner and the ACL entries by the OpenCelium user succeeds and gives the JSON form, with the ACL
	 * entries in any order.
	 */
	private void assertAccess(LoggedInUser reader, String key, String expected) throws JSONException {
		MvcTestResult access = ConnectorRequests.readAccess(mvc, reader.sessionJwt(), key);
		assertThat(access).as("the read of the owner and the ACL entries").hasStatusOk();
		JSONAssert.assertEquals("the owner and the ACL entries", expected, LoginRequests.bodyOf(access),
				JSONCompareMode.NON_EXTENSIBLE);
	}

	/** The JSON form of the owner and the ACL entries; the values must need no JSON escape. */
	private static String accessJson(String owner, String... entries) {
		return "{\"owner\": \"" + owner + "\", \"entries\": [" + String.join(", ", entries) + "]}";
	}

	/** The JSON form of the ACL entry of 1 OpenCelium user; the values must need no JSON escape. */
	private static String entry(String username, String level) {
		return "{\"user\": \"" + username + "\", \"level\": \"" + level + "\"}";
	}

	/** The JSON form of the ACL entry for each OpenCelium user of the tenant. */
	private static String everyoneEntry(String level) {
		return "{\"everyone\": true, \"level\": \"" + level + "\"}";
	}

	/** The response is {@code invalid-connector} with exactly these item errors, in this order. */
	private static void assertItemErrors(MvcTestResult change, String errors) throws JSONException {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-connector");
		JSONAssert.assertEquals(errors, JSON.readTree(LoginRequests.bodyOf(change)).get("errors").toString(),
				JSONCompareMode.STRICT);
	}

	/** The new owner reads the same read form with the same header {@code ETag} as before the refused change. */
	private void assertUnchanged(Moved moved, Read before) throws JSONException {
		Read now = read(moved.newOwner(), moved.key());
		assertThat(now.etag()).as("the header ETag after the refused change").isEqualTo(before.etag());
		JSONAssert.assertEquals("the read after the refused change", before.body(), now.body(),
				JSONCompareMode.STRICT);
	}

	/** The read shows the result {@code ok} of the last test and an {@code active} connector session. */
	private static void assertTestedWithASession(Read read) {
		assertThat(JsonPath.<String>read(read.body(), "$.test.status")).as("the status of the last test")
			.isEqualTo("ok");
		assertThat(JsonPath.<String>read(read.body(), "$.session.status")).as("the status of the connector session")
			.isEqualTo("active");
	}

	private static void assertTestOk(String description, MvcTestResult test) {
		assertThat(test).as(description).hasStatusOk();
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(test), "$.status")).as("the result of %s", description)
			.isEqualTo("ok");
	}

	/** The connector name of each item in the list of the OpenCelium user, by the connector key of the item. */
	private Map<String, String> namesInTheListOf(Owner reader) {
		MvcTestResult list = ConnectorRequests.list(mvc, reader.sessionJwt());
		assertThat(list).as("the list").hasStatusOk();
		List<Map<String, Object>> items = JsonPath.read(LoginRequests.bodyOf(list), "$");
		Map<String, String> names = new LinkedHashMap<>();
		for (Map<String, Object> item : items) {
			names.put((String) item.get("key"), (String) item.get("name"));
		}
		return names;
	}

	/**
	 * The user ID of each stored ACL entry of the connector, read with the plain template; {@code null} for the entry
	 * for each OpenCelium user.
	 */
	private List<String> storedEntryUserIds(String key) {
		Document stored = mongo.getCollection(CONNECTORS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored connector %s", key).isNotNull();
		return stored.getList(StoredAclForm.ACL, Document.class, List.of())
			.stream()
			.map(entry -> entry.getString(StoredAclForm.USER_ID))
			.toList();
	}

	/** The read of the connector by the OpenCelium user, which must succeed with 1 header {@code ETag}. */
	private Read read(LoggedInUser reader, String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		List<String> etags = read.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag of the read").hasSize(1);
		return new Read(LoginRequests.bodyOf(read), etags.get(0));
	}

	/** @return the JSON object with the text of each field; the other fields stay as they are */
	private static String with(String body, Map<String, String> fields) {
		ObjectNode changed = (ObjectNode) JSON.readTree(body);
		fields.forEach(changed::put);
		return changed.toString();
	}

	/**
	 * @param itemsAndTexts pairs of an item name and its text; {@code null} as a text gives a JSON {@code null}
	 * @return the body {@code {"values": {...}}} of a change
	 */
	private static String valuesBody(String... itemsAndTexts) {
		ObjectNode body = JSON.createObjectNode();
		ObjectNode values = body.putObject("values");
		for (int i = 0; i < itemsAndTexts.length; i += 2) {
			values.put(itemsAndTexts[i], itemsAndTexts[i + 1]);
		}
		return body.toString();
	}

	/** A body of a change of the name only; the name must need no JSON escape. */
	private static String nameBody(String name) {
		return "{\"name\": \"" + name + "\"}";
	}

	/** A connector with 2 kept credentials that moved from a deleted OpenCelium user to a new owner, who reads it. */
	private Moved aMovedConnector() {
		LoggedInUser admin = logInANewAdmin();
		Owner ben = anOwnerWithTheConnectorInvoker();
		LoggedInUser carl = logInANewUser();
		String key = make(ben, "Desk Prod");
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));
		assertThat(read(carl, key).etag()).as("the header ETag of the moved connector").isEqualTo(FIRST_ETAG);
		return new Moved(admin, carl, key);
	}

	/** A new OpenCelium user, logged in, and the invoker key of its upload of the connector example. */
	private Owner anOwnerWithTheConnectorInvoker() {
		LoggedInUser user = logInANewUser();
		return new Owner(user,
				InvokerChanges.upload(mvc, user, CONNECTOR_FILE_NAME, InvokerFiles.connectorExample()));
	}

	/** Replaces the invoker of the owner by an upload with replace whose operation has a fixed URL on another host. */
	private void changeTheHostOfTheInvoker(Owner owner) {
		String url = "url=\"{url}/tickets\"";
		assertThat(InvokerFiles.connectorExample()).as("the invoker file").containsOnlyOnce(url);
		String changed = InvokerFiles.connectorExample().replace(url, "url=\"https://api.example.net/tickets\"");
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile(CONNECTOR_FILE_NAME, changed))))
			.as("the invoker key of the replace")
			.containsExactly(owner.invokerKey());
	}

	/**
	 * Makes a connector of the owner with its invoker, a random value of each protected item and {@code blue} as
	 * {@code team}, and gives its connector key.
	 */
	private String make(Owner owner, String name) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(name, owner.invokerKey(),
						Map.of("apiKey", secretValue(), "$secret", secretValue(), "team", "blue")).toString()));
	}

	/**
	 * Uploads the token desk for the owner, makes its connector {@value #TOKEN_PROD} with the external system, and
	 * tests it, which must succeed and keep the token as the connector session. Gives the connector key.
	 */
	private String makeATestedTokenConnector(LoggedInUser owner, String token) {
		String invokerKey = InvokerChanges.upload(mvc, owner, "token-desk.xml",
				InvokerFiles.tokenDeskWithLifetime("{url}" + TOKEN_PATH, "3600"));
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(TOKEN_PROD, invokerKey,
						Map.of("url", externalSystem.url(), "clientSecret", secretValue())).toString()));
		answerTheToken(token);
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
		assertTestOk("the test before the move", ConnectorRequests.test(mvc, owner.sessionJwt(), key));
		return key;
	}

	/** Each request for a token gets this token; the last answer applies. */
	private static void answerTheToken(String token) {
		externalSystem.server().stubFor(post(urlPathEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(200)
			.withHeader(HttpHeaders.CONTENT_TYPE, "application/json")
			.withBody("{\"access_token\": \"" + token + "\"}")));
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN} only, the tenant admin, and logs it in. */
	private LoggedInUser logInANewAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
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

	/** A token that occurs in no other place. */
	private static String newToken() {
		return "Token-" + UUID.randomUUID();
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	/**
	 * A read of a connector.
	 *
	 * @param body the read form
	 * @param etag the value of the header {@code ETag}, for example {@code "1"} with the quotes
	 */
	private record Read(String body, String etag) {

	}

	/**
	 * An OpenCelium user who makes connectors.
	 *
	 * @param user       the logged-in OpenCelium user
	 * @param invokerKey the invoker key of the invoker of its connectors
	 */
	private record Owner(LoggedInUser user, String invokerKey) {

		String userId() {
			return user.userId();
		}

		String sessionJwt() {
			return user.sessionJwt();
		}

	}

	/**
	 * A connector after the delete of its first owner, with the revision number 1.
	 *
	 * @param admin    the tenant admin who sent the delete
	 * @param newOwner the new owner of the connector
	 * @param key      the connector key
	 */
	private record Moved(LoggedInUser admin, LoggedInUser newOwner, String key) {

	}

}
