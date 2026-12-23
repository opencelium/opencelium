package io.opencelium.core.variables.access;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.InvokerRequests.ListedAccess;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner of a global variable, the tenant admin and each OpenCelium user with the access level {@code admin} on it
 * read the owner and the ACL entries with {@code GET /api/global-variables/{key}/access}, and set, change or remove 1
 * ACL entry with {@code PUT /api/global-variables/{key}/access}, without the header {@code If-Match}. The 2 responses
 * show the username of the owner and the ACL entries, each with a username or with {@code everyone}. A global variable
 * accepts the 5 access levels {@code view}, {@code execute}, {@code edit}, {@code delete} and {@code admin} for 1
 * OpenCelium user, and {@code delete} or lower for each OpenCelium user of the tenant.
 * <p>
 * An ACL entry gives the read, and the read and the list show its access level. With {@code view} or {@code execute}, a
 * change, a delete, a share and a read of the ACL entries get the status code 403 with {@code access-denied}. A change
 * needs {@code edit}, a delete needs {@code delete}, and the 2 access endpoints need {@code admin}. After {@code none},
 * the OpenCelium user gets 404 with {@code global-variable-not-found}, the same response as for a key that no global
 * variable has. A share keeps the revision number and each field, and a change keeps the ACL entries.
 * <p>
 * Core reads the sender of the 2 access endpoints from the database: a deleted sender gets the status code 401, and a
 * sender who lost the role {@code ADMIN} is no tenant admin any more. Each share that changes an ACL entry writes 1 log
 * line with usernames only. No response of the 2 endpoints and no log line shows a value. The other OpenCelium users of
 * the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GlobalVariableAccessTest {

	private static final String NOT_FOUND = "global-variable-not-found";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String NEW_VALUE = "{ \"value\": \"Sales\" }";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableAccessTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	SecretProvider secrets;

	@Autowired
	TokenSignature signature;

	private StoredGlobalVariables storage;

	/** Each test starts without a global variable: an ACL entry for everyone shows in the list of each test. */
	@BeforeEach
	void removeEachVariable() {
		mongo.getCollection(GlobalVariableRequests.COLLECTION).deleteMany(new Document());
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit", "delete", "admin" })
	void shareGivesTheOwnerAndTheNewEntryWhenTheOwnerSharesWithAUserAtTheLevel(String level) throws JSONException {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);

		MvcTestResult share = share(owner, key, ben, level);

		assertAccess("the response of the share", share, owner, entry(ben, level));
		assertAccess("the read of the access", readAccess(owner, key), owner, entry(ben, level));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit", "delete", "admin" })
	void listAndReadShowTheAccessLevelOfTheEntryWhenTheOwnerSharesWithAUserAtTheLevel(String level) {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);

		assertShared(owner, key, ben, level);

		assertThat(listedBy(ben)).as("the list of the user with the entry")
			.isEqualTo(Map.of(key, new ListedAccess(usernameOf(owner), level)));
		MvcTestResult read = GlobalVariableRequests.read(mvc, ben.sessionJwt(), key);
		assertThat(read).as("the read of the user with the entry").hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.access").isEqualTo(level);
		assertThat(read).bodyJson().extractingPath("$.value").isEqualTo("Support");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit", "delete" })
	void listAndReadShowTheAccessLevelToAnotherUserUntilNoneWhenTheOwnerSharesWithEveryoneAtTheLevel(String level)
			throws JSONException {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);

		MvcTestResult share = shareWithEveryone(owner, key, level);

		assertAccess("the response of the share", share, owner, everyoneEntry(level));
		assertAccess("the read of the access", readAccess(owner, key), owner, everyoneEntry(level));
		assertThat(listedBy(ben)).as("the list of another user")
			.isEqualTo(Map.of(key, new ListedAccess(usernameOf(owner), level)));
		assertThat(GlobalVariableRequests.read(mvc, ben.sessionJwt(), key)).as("the read of another user")
			.hasStatusOk()
			.bodyJson()
			.extractingPath("$.access")
			.isEqualTo(level);
		assertThat(shareWithEveryone(owner, key, "none")).as("the removal of the entry for everyone").hasStatusOk();
		assertThat(listedBy(ben)).as("the list of another user after the removal").isEmpty();
	}

	@Test
	void listShowsTheHigherAccessLevelWhenTheUserAndEveryoneHaveAnEntry() {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String higherForTheUser = make(owner);
		String higherForEveryone = make(owner);

		assertShared(owner, higherForTheUser, ben, "edit");
		assertThat(shareWithEveryone(owner, higherForTheUser, "view")).as("the share with everyone").hasStatusOk();
		assertShared(owner, higherForEveryone, ben, "view");
		assertThat(shareWithEveryone(owner, higherForEveryone, "execute")).as("the share with everyone").hasStatusOk();

		String username = usernameOf(owner);
		assertThat(listedBy(ben)).as("the list of the user")
			.isEqualTo(Map.of(higherForTheUser, new ListedAccess(username, "edit"), higherForEveryone,
					new ListedAccess(username, "execute")));
	}

	/** The sender also tries to give itself {@code admin}. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute" })
	void changeDeleteShareAndReadAccessGiveAccessDeniedAndChangeNothingWhenTheEntryOfTheSenderIsBelowEdit(
			String level) {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String key = make(owner);
		assertShared(owner, key, ben, level);
		Document before = storage.variable(key);

		LoginRequests.assertProblem(change(ben, key), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(delete(ben, key), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(share(ben, key, carl, "view"), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(share(ben, key, ben, "admin"), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(readAccess(ben, key), HttpStatus.FORBIDDEN, ACCESS_DENIED);

		assertThat(storage.variable(key)).as("the global variable after the refused requests").isEqualTo(before);
	}

	/** The change is the only request that core keeps, and it keeps the ACL entry of the sender. */
	@Test
	void changeGivesTheNewValueAndDeleteShareAndReadAccessGiveAccessDeniedWhenTheEntryOfTheSenderIsEdit()
			throws JSONException {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String key = make(owner);
		assertShared(owner, key, ben, "edit");

		MvcTestResult change = change(ben, key);

		assertThat(change).as("the change").hasStatusOk().bodyJson().extractingPath("$.value").isEqualTo("Sales");
		LoginRequests.assertProblem(delete(ben, key), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(share(ben, key, carl, "view"), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(readAccess(ben, key), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(GlobalVariableRequests.read(mvc, owner.sessionJwt(), key)).as("the read of the owner")
			.hasStatusOk()
			.bodyJson()
			.extractingPath("$.value")
			.isEqualTo("Sales");
		assertAccess("the read of the access", readAccess(owner, key), owner, entry(ben, "edit"));
	}

	@Test
	void shareAndReadAccessGiveAccessDeniedAndDeleteRemovesTheVariableWhenTheEntryOfTheSenderIsDelete() {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String key = make(owner);
		assertShared(owner, key, ben, "delete");

		LoginRequests.assertProblem(share(ben, key, carl, "view"), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(readAccess(ben, key), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		MvcTestResult delete = delete(ben, key);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		LoginRequests.assertProblem(GlobalVariableRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
	}

	/** The sender is not the owner, and the response names the owner of the global variable. */
	@Test
	void shareRemovesTheEntryAndKeepsTheOtherEntriesWhenAUserWithAnAdminEntrySetsNone() throws JSONException {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String key = make(owner);
		assertShared(owner, key, ben, "admin");
		assertShared(owner, key, carl, "execute");
		assertThat(shareWithEveryone(owner, key, "view")).as("the share with everyone").hasStatusOk();

		MvcTestResult removal = share(ben, key, carl, "none");

		assertAccess("the response of the removal", removal, owner, entry(ben, "admin"), everyoneEntry("view"));
		assertAccess("the read of the access by the owner", readAccess(owner, key), owner, entry(ben, "admin"),
				everyoneEntry("view"));
		assertAccess("the read of the access by the user with admin", readAccess(ben, key), owner,
				entry(ben, "admin"), everyoneEntry("view"));
	}

	@Test
	void eachRequestGivesNotFoundAndTheListIsEmptyWhenTheOwnerSetsTheEntryOfTheUserToNone() throws JSONException {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);
		assertShared(owner, key, ben, "admin");
		assertThat(GlobalVariableRequests.read(mvc, ben.sessionJwt(), key)).as("the read before the removal")
			.hasStatusOk();

		MvcTestResult removal = share(owner, key, ben, "none");

		assertAccess("the response of the removal", removal, owner);
		LoginRequests.assertProblem(GlobalVariableRequests.read(mvc, ben.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
		LoginRequests.assertProblem(change(ben, key), HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(delete(ben, key), HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(share(ben, key, ben, "view"), HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(readAccess(ben, key), HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(listedBy(ben)).as("the list of the user without the entry").isEmpty();
	}

	/** A change needs the revision number that the HTTP client read, so a share must not make it old. */
	@Test
	void shareKeepsTheRevisionNumberAndEachFieldWhenItSetsChangesAndRemovesAnEntry() {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);
		Document before = storage.variable(key);

		for (String level : List.of("edit", "execute", "none")) {
			assertShared(owner, key, ben, level);

			assertThat(GlobalVariableRequests.read(mvc, owner.sessionJwt(), key).getResponse()
				.getHeaders(HttpHeaders.ETAG)).as("the header ETag after the share with the level %s", level)
				.containsExactly(FIRST_ETAG);
			assertThat(withoutTheEntries(storage.variable(key)))
				.as("the global variable after the share with the level %s", level)
				.isEqualTo(withoutTheEntries(before));
		}
	}

	@Test
	void shareSetsTheEntryAndKeepsTheOwnerWhenTheTenantAdminSharesAVariableOfAnotherOwner() throws JSONException {
		LoggedInUser owner = logInAMember();
		LoggedInUser admin = logInAnAdmin();
		LoggedInUser ben = logInAMember();
		String key = make(owner);

		MvcTestResult share = share(admin, key, ben, "execute");

		assertAccess("the response of the share", share, owner, entry(ben, "execute"));
		assertAccess("the read of the access by the tenant admin", readAccess(admin, key), owner,
				entry(ben, "execute"));
	}

	/** {@code OWNER} stands for the username of the owner. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedShares")
	void shareGivesTheErrorCodeAndChangesNothingWhenCoreRefusesTheEntry(String form, String body, String code) {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);
		assertShared(owner, key, ben, "execute");
		Document before = storage.variable(key);

		MvcTestResult share = GlobalVariableRequests.share(mvc, owner.sessionJwt(), key,
				body.replace("OWNER", usernameOf(owner)));

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, code);
		assertThat(storage.variable(key)).as("the global variable after the refused share").isEqualTo(before);
	}

	static Stream<Arguments> refusedShares() {
		return Stream.of(
				arguments("a lower level for the owner", "{\"user\": \"OWNER\", \"level\": \"edit\"}",
						"owner-access-entry"),
				arguments("none for the owner", "{\"user\": \"OWNER\", \"level\": \"none\"}", "owner-access-entry"),
				arguments("an unknown user", "{\"user\": \"nobody@example.com\", \"level\": \"execute\"}",
						"unknown-user"),
				arguments("admin for everyone", "{\"everyone\": true, \"level\": \"admin\"}",
						"invalid-access-request"),
				arguments("an unknown level", "{\"everyone\": true, \"level\": \"read\"}", "invalid-access-request"),
				arguments("a body without a level", "{\"everyone\": true}", "invalid-access-request"));
	}

	/**
	 * The global variable has an ACL entry for another OpenCelium user. The body of the second share is not correct, so
	 * core examines the access before the body. The test then deletes the global variable, so that the 2 responses for 1
	 * key can be equal in each byte.
	 */
	@Test
	void readAccessAndShareGiveTheResponseOfAnUnknownKeyAndChangeNothingWhenTheSenderHasNoAccess() {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser other = logInAMember();
		String key = make(owner);
		assertShared(owner, key, ben, "admin");
		Document before = storage.variable(key);

		MvcTestResult read = readAccess(other, key);
		MvcTestResult share = share(other, key, other, "admin");
		MvcTestResult invalidShare = GlobalVariableRequests.share(mvc, other.sessionJwt(), key,
				"{\"level\": \"view\"}");

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(invalidShare, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(storage.variable(key)).as("the global variable after the refused requests").isEqualTo(before);
		assertThat(delete(owner, key)).as("the delete of the owner").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(LoginRequests.bodyOf(read)).as("the response of the read of the access")
			.isEqualTo(LoginRequests.bodyOf(readAccess(other, key)));
		assertThat(LoginRequests.bodyOf(share)).as("the response of the share")
			.isEqualTo(LoginRequests.bodyOf(share(other, key, other, "admin")));
	}

	@Test
	void readAccessAndShareGiveNotFoundWhenNoVariableHasTheKey() {
		LoggedInUser ben = logInAMember();
		String key = unknownKey();

		for (LoggedInUser sender : List.of(logInAMember(), logInAnAdmin())) {
			LoginRequests.assertProblem(readAccess(sender, key), HttpStatus.NOT_FOUND, NOT_FOUND);
			LoginRequests.assertProblem(share(sender, key, ben, "view"), HttpStatus.NOT_FOUND, NOT_FOUND);
		}
	}

	/** The test moves the global variable to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void readAccessAndShareGiveNotFoundToTheOwnerAndTheTenantAdminWhenTheVariableIsInAnotherTenant() {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);
		storage.setField(key, "tenantId", "another-tenant");
		Document before = storage.variable(key);

		for (LoggedInUser sender : List.of(owner, logInAnAdmin())) {
			LoginRequests.assertProblem(readAccess(sender, key), HttpStatus.NOT_FOUND, NOT_FOUND);
			LoginRequests.assertProblem(share(sender, key, ben, "view"), HttpStatus.NOT_FOUND, NOT_FOUND);
		}

		assertThat(storage.variable(key)).as("the global variable of the other tenant").isEqualTo(before);
	}

	/** The session JWT of the deleted tenant admin is still valid, and the answer is the same for an unknown key. */
	@Test
	void readAccessAndShareGiveStatus401WithoutABodyAndChangeNothingWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		LoggedInUser deletedAdmin = logInAnAdmin();
		String key = make(owner);
		Document before = storage.variable(key);
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), deletedAdmin.userId()))
			.as("the delete of the tenant admin")
			.hasStatus(HttpStatus.NO_CONTENT);

		for (String anyKey : List.of(key, unknownKey())) {
			assertDeletedSenderAnswer(readAccess(deletedAdmin, anyKey));
			assertDeletedSenderAnswer(share(deletedAdmin, anyKey, ben, "admin"));
		}

		assertThat(storage.variable(key)).as("the global variable after the refused requests").isEqualTo(before);
	}

	/** The session JWT of the sender still has the role {@code ADMIN}. */
	@Test
	void readAccessAndShareGiveNotFoundAndChangeNothingWhenTheSenderLostTheAdminRoleAfterItsLogin() {
		LoggedInUser owner = logInAMember();
		LoggedInUser formerAdmin = logInAnAdmin();
		String key = make(owner);
		Document before = storage.variable(key);
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), formerAdmin.userId(),
				"{\"roles\": [\"MEMBER\"]}"))
			.as("the change of the roles")
			.hasStatusOk();

		LoginRequests.assertProblem(readAccess(formerAdmin, key), HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(share(formerAdmin, key, formerAdmin, "admin"), HttpStatus.NOT_FOUND, NOT_FOUND);

		assertThat(storage.variable(key)).as("the global variable after the refused requests").isEqualTo(before);
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void readAccessAndShareNeedASessionJwtAndNoRoleWhenTheOwnerShares() throws JSONException {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);
		String body = InvokerRequests.shareBody(usernameOf(ben), "execute");
		LoggedInUser withoutARole = new LoggedInUser(owner.userId(),
				SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of()));

		MvcTestResult withoutASession = mvc.put()
			.uri(GlobalVariableRequests.PATH + "/{key}/access", key)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)
			.exchange();

		assertThat(withoutASession).as("the share without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(storage.entriesOf(key)).as("the ACL entries after the refused share").isEmpty();
		assertAccess("the share without a role", share(withoutARole, key, ben, "execute"), owner,
				entry(ben, "execute"));
		assertAccess("the read of the access without a role", readAccess(withoutARole, key), owner,
				entry(ben, "execute"));
	}

	/** The last share asks for the state that the ACL entries have already. */
	@Test
	void shareWritesOneInfoLineWithTheKeyTheLevelAndTheUsernamesOnlyWhenItChangesAnEntry(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String key = make(owner);

		int beforeTheSet = output.getAll().length();
		assertShared(owner, key, ben, "execute");
		List<String> ofTheSet = linesWithTheKey(output, beforeTheSet, key);
		int beforeEveryone = output.getAll().length();
		assertThat(shareWithEveryone(owner, key, "view")).as("the share with everyone").hasStatusOk();
		List<String> ofEveryone = linesWithTheKey(output, beforeEveryone, key);
		int beforeTheRemoval = output.getAll().length();
		assertShared(owner, key, ben, "none");
		List<String> ofTheRemoval = linesWithTheKey(output, beforeTheRemoval, key);
		int beforeTheRepeat = output.getAll().length();
		assertShared(owner, key, ben, "none");
		List<String> ofTheRepeat = linesWithTheKey(output, beforeTheRepeat, key);

		assertShareLine(ofTheSet, "execute", owner, ben, usernameOf(ben));
		assertShareLine(ofEveryone, "view", owner, ben, "everyone");
		assertShareLine(ofTheRemoval, "none", owner, ben, usernameOf(ben));
		assertThat(ofTheRepeat).as("the log lines of the share that changes nothing").isEmpty();
	}

	@Test
	void shareAndReadAccessShowNoValueAndTheReadGivesTheMaskWhenTheVariableIsSecret(CapturedOutput output)
			throws JSONException {
		LoggedInUser owner = logInAMember();
		LoggedInUser ben = logInAMember();
		String value = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests
					.secretBody(GlobalVariableRequests.aName(), value, "https://chat.example.com")
					.toString()));
		String secretId = storage.secretIdOf(key);

		MvcTestResult share = share(owner, key, ben, "execute");
		MvcTestResult readAccess = readAccess(owner, key);
		MvcTestResult read = GlobalVariableRequests.read(mvc, ben.sessionJwt(), key);

		assertAccess("the response of the share", share, owner, entry(ben, "execute"));
		assertAccess("the read of the access", readAccess, owner, entry(ben, "execute"));
		assertThat(read).as("the read of the user with the entry").hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.value").isEqualTo("****");
		assertThat(LoginRequests.bodyOf(read)).as("the read of the user with the entry").doesNotContain(value);
		assertThat(output.getAll()).as("the log").doesNotContain(value);
		assertThat(storage.secretIdOf(key)).as("the secret of the global variable").isEqualTo(secretId);
		assertThat(storage.plaintextOf(secretId)).as("the value in the secret storage").isEqualTo(value);
	}

	private MvcTestResult share(LoggedInUser sender, String key, LoggedInUser user, String level) {
		return GlobalVariableRequests.share(mvc, sender.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level));
	}

	private MvcTestResult shareWithEveryone(LoggedInUser sender, String key, String level) {
		return GlobalVariableRequests.share(mvc, sender.sessionJwt(), key,
				InvokerRequests.shareWithEveryoneBody(level));
	}

	private MvcTestResult readAccess(LoggedInUser reader, String key) {
		return GlobalVariableRequests.readAccess(mvc, reader.sessionJwt(), key);
	}

	/** A change of the value to {@code Sales}, with the revision number 1. */
	private MvcTestResult change(LoggedInUser sender, String key) {
		return GlobalVariableRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, NEW_VALUE);
	}

	private MvcTestResult delete(LoggedInUser sender, String key) {
		return GlobalVariableRequests.delete(mvc, sender.sessionJwt(), key);
	}

	/** A share with 1 OpenCelium user that must succeed. */
	private void assertShared(LoggedInUser sender, String key, LoggedInUser user, String level) {
		assertThat(share(sender, key, user, level)).as("the share with the level %s", level).hasStatusOk();
	}

	/** The response has the status code 200 and exactly the username of the owner and the ACL entries, in any order. */
	private void assertAccess(String description, MvcTestResult response, LoggedInUser owner, String... entries)
			throws JSONException {
		assertThat(response).as(description).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String expected = "{\"owner\": \"" + usernameOf(owner) + "\", \"entries\": [" + String.join(", ", entries)
				+ "]}";
		JSONAssert.assertEquals(description, expected, LoginRequests.bodyOf(response), JSONCompareMode.NON_EXTENSIBLE);
	}

	/** The JSON form of the ACL entry of 1 OpenCelium user; the values must need no JSON escape. */
	private String entry(LoggedInUser user, String level) {
		return "{\"user\": \"" + usernameOf(user) + "\", \"level\": \"" + level + "\"}";
	}

	/** The JSON form of the ACL entry for each OpenCelium user of the tenant. */
	private static String everyoneEntry(String level) {
		return "{\"everyone\": true, \"level\": \"" + level + "\"}";
	}

	/** The answer to a request without a valid token: 401, the header {@code WWW-Authenticate} and no body. */
	private static void assertDeletedSenderAnswer(MvcTestResult answer) {
		assertThat(answer).as("the answer to a deleted sender").hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(answer.getResponse().getHeaders(HttpHeaders.WWW_AUTHENTICATE)).as("the header WWW-Authenticate")
			.singleElement()
			.asString()
			.startsWith("Bearer");
		assertThat(answer).bodyText().isEmpty();
	}

	/**
	 * The share wrote 1 line at the level INFO with the new access level, the username of the sender and the subject of
	 * the ACL entry, and without a user ID.
	 */
	private void assertShareLine(List<String> lines, String level, LoggedInUser sender, LoggedInUser user,
			String subject) {
		assertThat(lines).as("the log lines of the share with the level %s", level).hasSize(1);
		assertThat(lines.getFirst()).contains(" INFO ", usernameOf(sender), subject)
			.containsPattern("\\bglobal variable\\b")
			.containsPattern("\\b" + level + "\\b")
			.doesNotContain(sender.userId(), user.userId());
	}

	/** The lines of the log after the mark that hold the global variable key. */
	private static List<String> linesWithTheKey(CapturedOutput output, int mark, String key) {
		return output.getAll().substring(mark).lines().filter(line -> line.contains(key)).toList();
	}

	/** The owner and the access level of each global variable in the list of the OpenCelium user, by its key. */
	private Map<String, ListedAccess> listedBy(LoggedInUser reader) {
		return InvokerRequests.listedAccessOf(GlobalVariableRequests.list(mvc, reader.sessionJwt()));
	}

	private static Document withoutTheEntries(Document stored) {
		Document others = new Document(stored);
		others.remove("acl");
		return others;
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN}, a tenant admin, and logs it in. */
	private LoggedInUser logInAnAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	/** Makes a global variable with the value {@code Support} and without an ACL entry, and gives its key. */
	private String make(LoggedInUser owner) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "\"Support\"").toString()));
	}

	private String usernameOf(LoggedInUser user) {
		return LoginRequests.usernameOf(mongo, user);
	}

	/** A key that no global variable has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
