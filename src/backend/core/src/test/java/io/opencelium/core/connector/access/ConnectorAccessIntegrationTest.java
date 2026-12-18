package io.opencelium.core.connector.access;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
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

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The owner of a connector, and each OpenCelium user with the access level {@code admin} on it, reads the owner and the
 * ACL entries with {@code GET /api/connectors/{key}/access} and sets, changes or removes 1 ACL entry with
 * {@code PUT /api/connectors/{key}/access}, without the header {@code If-Match}. A connector accepts the 5 access
 * levels {@code view}, {@code execute}, {@code edit}, {@code delete} and {@code admin} for 1 OpenCelium user, and
 * {@code delete} or lower for each OpenCelium user of the tenant. The response has the status code 200: the username of
 * the owner and the ACL entries, each with only the username of its OpenCelium user or with {@code everyone}. The level
 * {@code none} removes the ACL entry, and the OpenCelium user of a removed ACL entry then gets 404. A share keeps the
 * revision number of the connector.
 * <p>
 * Each share that changes an ACL entry writes 1 log line at the log level INFO with the word {@code connector}, the
 * connector key, the new access level, the username of the sender and the username of the ACL entry or
 * {@code everyone}, with no user ID and no email. A share that changes nothing writes no line. The connector keys are
 * random, so a line with the connector key of a case belongs to that case.
 * <p>
 * A refused share changes nothing. Core refuses with the status code 400: each request that names the owner, also with
 * {@code none}, with {@code owner-access-entry}; an unknown username or email with {@code unknown-user}; the level
 * {@code admin} for {@code everyone} with {@code invalid-access-request}. An access level below {@code admin} gets the
 * status code 403 with {@code access-denied} at the read and at the share of the access. A connector key that no
 * connector has and a connector without access give 404 with {@code connector-not-found}; core examines the access
 * before the body. A test gives each ACL entry through the share endpoint. The OpenCelium users of the tests have no
 * role. The invoker of the tests is {@link InvokerFiles#connectorExample()}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorAccessIntegrationTest {

	private static final String NOT_FOUND_CODE = "connector-not-found";

	private static final String FIRST_ETAG = "\"1\"";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorAccessIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit", "delete", "admin" })
	void shareGivesTheOwnerAndTheNewEntryWhenTheOwnerSharesTheConnectorWithAUserAtTheLevel(String level)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		UserDocument ben = storeUser();
		String key = make(owner);

		MvcTestResult share = share(owner.sessionJwt(), key, ben.username(), level);

		assertThat(share).as("the share at %s", level).hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String expected = accessJson(owner.username(), entry(ben.username(), level));
		JSONAssert.assertEquals("the response of the share", expected, LoginRequests.bodyOf(share),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals("the read of the access", expected, accessOf(owner.sessionJwt(), key),
				JSONCompareMode.STRICT);
	}

	/** The entry for everyone at {@code execute} gives each OpenCelium user of the tenant the read. */
	@Test
	void shareGivesTheEntryForEveryoneAndAnotherUserReadsTheConnectorWhenTheOwnerSharesWithEveryoneAtExecute()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner);

		MvcTestResult share = ConnectorRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareWithEveryoneBody("execute"));

		assertThat(share).as("the share with everyone at execute").hasStatusOk();
		String expected = accessJson(owner.username(), everyoneEntry("execute"));
		JSONAssert.assertEquals("the response of the share", expected, LoginRequests.bodyOf(share),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals("the read of the access", expected, accessOf(owner.sessionJwt(), key),
				JSONCompareMode.STRICT);
		assertThat(ConnectorRequests.read(mvc, ben.sessionJwt(), key)).as("the read of another user")
			.hasStatusOk();
	}

	/**
	 * The sender is not the owner: an ACL entry {@code admin} gives the access endpoints. The response and the read of
	 * the access by the owner and by the sender show the other entries.
	 */
	@Test
	void shareRemovesTheEntryAndKeepsTheOtherEntriesWhenAUserWithAnAdminEntrySetsNone() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		UserDocument carl = storeUser();
		String key = make(owner);
		assertShared(owner.sessionJwt(), key, usernameOf(ben), "admin");
		assertShared(owner.sessionJwt(), key, carl.username(), "execute");
		assertSharedWithEveryone(owner.sessionJwt(), key, "view");

		MvcTestResult removal = share(ben.sessionJwt(), key, carl.username(), "none");

		assertThat(removal).as("the removal").hasStatusOk();
		String expected = accessJson(owner.username(), entry(usernameOf(ben), "admin"), everyoneEntry("view"));
		JSONAssert.assertEquals("the response of the removal", expected, LoginRequests.bodyOf(removal),
				JSONCompareMode.NON_EXTENSIBLE);
		JSONAssert.assertEquals("the read of the access by the owner", expected, accessOf(owner.sessionJwt(), key),
				JSONCompareMode.NON_EXTENSIBLE);
		JSONAssert.assertEquals("the read of the access by the user with admin", expected,
				accessOf(ben.sessionJwt(), key), JSONCompareMode.NON_EXTENSIBLE);
	}

	@Test
	void shareRemovesTheEntryForEveryoneAndKeepsTheUserEntryWhenTheOwnerSetsNoneForEveryone() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		UserDocument ben = storeUser();
		String key = make(owner);
		assertShared(owner.sessionJwt(), key, ben.username(), "execute");
		assertSharedWithEveryone(owner.sessionJwt(), key, "delete");

		MvcTestResult removal = ConnectorRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareWithEveryoneBody("none"));

		assertThat(removal).as("the removal of the entry for everyone").hasStatusOk();
		String expected = accessJson(owner.username(), entry(ben.username(), "execute"));
		JSONAssert.assertEquals("the response of the removal", expected, LoginRequests.bodyOf(removal),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals("the read of the access", expected, accessOf(owner.sessionJwt(), key),
				JSONCompareMode.STRICT);
	}

	@Test
	void readAndChangeFieldsGiveConnectorNotFoundWhenTheOwnerSetsTheEntryOfTheUserToNone() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner);
		assertShared(owner.sessionJwt(), key, usernameOf(ben), "edit");
		assertThat(ConnectorRequests.read(mvc, ben.sessionJwt(), key)).as("the read before the removal")
			.hasStatusOk();

		assertShared(owner.sessionJwt(), key, usernameOf(ben), "none");

		MvcTestResult read = ConnectorRequests.read(mvc, ben.sessionJwt(), key);
		MvcTestResult change = ConnectorRequests.changeFields(mvc, ben.sessionJwt(), key, FIRST_ETAG,
				"{\"name\": \"Desk Stage\"}");
		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
	}

	@Test
	void shareKeepsTheRevisionNumberWhenItSetsChangesAndRemovesEntries() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		UserDocument ben = storeUser();
		String key = make(owner);
		assertThat(etagsOfTheRead(owner.sessionJwt(), key)).as("the header ETag of the new connector")
			.containsExactly(FIRST_ETAG);

		assertShared(owner.sessionJwt(), key, ben.username(), "edit");
		List<String> afterTheSet = etagsOfTheRead(owner.sessionJwt(), key);
		assertShared(owner.sessionJwt(), key, ben.username(), "execute");
		List<String> afterTheChange = etagsOfTheRead(owner.sessionJwt(), key);
		assertSharedWithEveryone(owner.sessionJwt(), key, "view");
		List<String> afterTheShareWithEveryone = etagsOfTheRead(owner.sessionJwt(), key);
		assertShared(owner.sessionJwt(), key, ben.username(), "none");
		List<String> afterTheRemoval = etagsOfTheRead(owner.sessionJwt(), key);

		assertThat(afterTheSet).as("the header ETag after the new entry").containsExactly(FIRST_ETAG);
		assertThat(afterTheChange).as("the header ETag after the change of the entry").containsExactly(FIRST_ETAG);
		assertThat(afterTheShareWithEveryone).as("the header ETag after the entry for everyone")
			.containsExactly(FIRST_ETAG);
		assertThat(afterTheRemoval).as("the header ETag after the removal of the entry").containsExactly(FIRST_ETAG);
	}

	/** The share by email in upper case names the OpenCelium user ben; the log line shows only usernames. */
	@Test
	void shareWritesOneInfoLineWithTheConnectorKeyTheLevelAndTheUsernamesOnlyWhenItChangesAnEntry(
			CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String email = newEmail();
		UserDocument ben = storeUserWithEmail(email);
		String key = make(owner);

		int beforeTheSet = output.getAll().length();
		assertShared(owner.sessionJwt(), key, email.toUpperCase(Locale.ROOT), "execute");
		List<String> setLines = linesWithTheKey(output, beforeTheSet, key);
		int beforeTheChange = output.getAll().length();
		assertShared(owner.sessionJwt(), key, ben.username(), "edit");
		List<String> changeLines = linesWithTheKey(output, beforeTheChange, key);
		int beforeTheRemoval = output.getAll().length();
		assertShared(owner.sessionJwt(), key, ben.username(), "none");
		List<String> removalLines = linesWithTheKey(output, beforeTheRemoval, key);

		for (Map.Entry<String, List<String>> change : Map.of("execute", setLines, "edit", changeLines, "none",
				removalLines).entrySet()) {
			assertThat(change.getValue()).as("the log lines of the change to %s", change.getKey()).singleElement()
				.satisfies(line -> assertThat(line).contains(" INFO ", owner.username(), ben.username())
					.containsPattern("\\bconnector\\b")
					.containsPattern("(?i)\\b" + change.getKey() + "\\b")
					.doesNotContainIgnoringCase(email)
					.doesNotContain(ben.id(), owner.user().userId()));
		}
	}

	@Test
	void shareWritesOneInfoLineWithEveryoneAndTheUsernameOfTheSenderOnlyWhenAUserWithAnAdminEntrySharesWithEveryone(
			CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner);
		assertShared(owner.sessionJwt(), key, usernameOf(ben), "admin");
		int mark = output.getAll().length();

		assertSharedWithEveryone(ben.sessionJwt(), key, "execute");

		assertThat(linesWithTheKey(output, mark, key)).as("the log lines of the share with everyone").singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", usernameOf(ben))
				.containsPattern("\\bconnector\\b")
				.containsPattern("(?i)\\beveryone\\b")
				.containsPattern("(?i)\\bexecute\\b")
				.doesNotContain(ben.userId(), owner.user().userId()));
	}

	@Test
	void shareWritesNoLineWhenItChangesNoEntry(CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		UserDocument ben = storeUser();
		UserDocument carl = storeUser();
		String key = make(owner);
		assertShared(owner.sessionJwt(), key, ben.username(), "execute");
		int mark = output.getAll().length();

		assertShared(owner.sessionJwt(), key, ben.username(), "execute");
		assertShared(owner.sessionJwt(), key, carl.username(), "none");

		assertThat(linesWithTheKey(output, mark, key)).as("the log lines of the shares that change nothing")
			.isEmpty();
	}

	@Test
	void shareGivesOwnerAccessEntryAndChangesNothingWhenTheEntryNamesTheOwner() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner);
		assertShared(owner.sessionJwt(), key, usernameOf(ben), "admin");
		String before = accessOf(owner.sessionJwt(), key);

		MvcTestResult byTheOwner = share(owner.sessionJwt(), key, owner.username(), "edit");
		MvcTestResult byTheAdmin = share(ben.sessionJwt(), key, owner.username(), "none");

		LoginRequests.assertProblem(byTheOwner, HttpStatus.BAD_REQUEST, "owner-access-entry");
		LoginRequests.assertProblem(byTheAdmin, HttpStatus.BAD_REQUEST, "owner-access-entry");
		assertThat(accessOf(owner.sessionJwt(), key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void shareGivesUnknownUserWithoutTheTextAndChangesNothingWhenNoUserOfTheTenantHasTheUsernameOrTheEmail() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner);
		String before = accessOf(owner.sessionJwt(), key);
		String unknownUsername = "user" + randomHex();
		String unknownEmail = newEmail();

		MvcTestResult byUsername = share(owner.sessionJwt(), key, unknownUsername, "execute");
		MvcTestResult byEmail = share(owner.sessionJwt(), key, unknownEmail, "execute");

		LoginRequests.assertProblem(byUsername, HttpStatus.BAD_REQUEST, "unknown-user");
		LoginRequests.assertProblem(byEmail, HttpStatus.BAD_REQUEST, "unknown-user");
		assertThat(LoginRequests.bodyOf(byUsername)).as("the response to the unknown username")
			.doesNotContain(unknownUsername);
		assertThat(LoginRequests.bodyOf(byEmail)).as("the response to the unknown email")
			.doesNotContainIgnoringCase(unknownEmail);
		assertThat(accessOf(owner.sessionJwt(), key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void shareGivesInvalidAccessRequestAndChangesNothingWhenTheLevelForEveryoneIsAdmin() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner);
		String before = accessOf(owner.sessionJwt(), key);

		MvcTestResult share = ConnectorRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareWithEveryoneBody("admin"));

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, "invalid-access-request");
		assertThat(accessOf(owner.sessionJwt(), key)).as("the read of the access").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit", "delete" })
	void readAccessAndShareGiveAccessDeniedAndChangeNothingWhenTheEntryOfTheSenderIsBelowAdmin(String level) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		UserDocument carl = storeUser();
		String key = make(owner);
		assertShared(owner.sessionJwt(), key, usernameOf(ben), level);
		String before = accessOf(owner.sessionJwt(), key);

		MvcTestResult read = ConnectorRequests.readAccess(mvc, ben.sessionJwt(), key);
		MvcTestResult share = share(ben.sessionJwt(), key, carl.username(), "view");

		LoginRequests.assertProblem(read, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(share, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(accessOf(owner.sessionJwt(), key)).as("the read of the access").isEqualTo(before);
	}

	@Test
	void readAccessAndShareGiveConnectorNotFoundWhenNoConnectorHasTheKey() {
		LoggedInUser user = logInANewUser();
		UserDocument ben = storeUser();
		String key = unknownKey();

		MvcTestResult read = ConnectorRequests.readAccess(mvc, user.sessionJwt(), key);
		MvcTestResult share = share(user.sessionJwt(), key, ben.username(), "view");

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
	}

	/**
	 * Core examines the access before the body and the user, so a sender without access does not learn whether a
	 * username exists.
	 */
	@Test
	void shareGivesConnectorNotFoundAndChangesNothingWhenTheSenderHasNoAccessAndTheBodyOrTheUserIsWrong() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser other = logInANewUser();
		String key = make(owner);
		String before = accessOf(owner.sessionJwt(), key);

		MvcTestResult invalidBody = ConnectorRequests.share(mvc, other.sessionJwt(), key, "{\"level\": \"view\"}");
		MvcTestResult unknownUser = share(other.sessionJwt(), key, "user" + randomHex(), "view");

		LoginRequests.assertProblem(invalidBody, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		LoginRequests.assertProblem(unknownUser, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(accessOf(owner.sessionJwt(), key)).as("the read of the access").isEqualTo(before);
	}

	private MvcTestResult share(String sessionJwt, String key, String user, String level) {
		return ConnectorRequests.share(mvc, sessionJwt, key, InvokerRequests.shareBody(user, level));
	}

	/** A share with 1 OpenCelium user that must succeed. */
	private void assertShared(String sessionJwt, String key, String user, String level) {
		assertThat(share(sessionJwt, key, user, level)).as("the share with the level %s", level).hasStatusOk();
	}

	/** A share with each OpenCelium user of the tenant that must succeed. */
	private void assertSharedWithEveryone(String sessionJwt, String key, String level) {
		assertThat(ConnectorRequests.share(mvc, sessionJwt, key, InvokerRequests.shareWithEveryoneBody(level)))
			.as("the share with everyone at the level %s", level).hasStatusOk();
	}

	/** The body of the read of the access by the OpenCelium user, which must succeed. */
	private String accessOf(String sessionJwt, String key) {
		MvcTestResult access = ConnectorRequests.readAccess(mvc, sessionJwt, key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return LoginRequests.bodyOf(access);
	}

	/** The values of the header {@code ETag} of a read of the connector, which must succeed. */
	private List<String> etagsOfTheRead(String sessionJwt, String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, sessionJwt, key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		return read.getResponse().getHeaders(HttpHeaders.ETAG);
	}

	/** The lines of the log after the mark that hold the connector key. */
	private static List<String> linesWithTheKey(CapturedOutput output, int mark, String key) {
		return output.getAll().substring(mark).lines().filter(line -> line.contains(key)).toList();
	}

	/**
	 * A new OpenCelium user, logged in, with its username and the invoker key of its upload of
	 * {@link InvokerFiles#connectorExample()}.
	 */
	private Owner anOwnerWithTheConnectorInvoker() {
		LoggedInUser user = logInANewUser();
		String invokerKey = InvokerChanges.upload(mvc, user, "connector-desk.xml", InvokerFiles.connectorExample());
		return new Owner(user, usernameOf(user), invokerKey);
	}

	/** Makes the connector {@code Desk Prod} of the owner with a value of the required protected item. */
	private String make(Owner owner) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue())).toString()));
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Stores an OpenCelium user of the self-host tenant without a role, with a username that no other case uses. */
	private UserDocument storeUser() {
		return UserFixture.aUserWithoutPassword("user" + randomHex()).storeIn(tenantRunner, documents);
	}

	/** Stores an OpenCelium user as {@link #storeUser()} does, with the email. */
	private UserDocument storeUserWithEmail(String email) {
		return UserFixture.aUserWithoutPassword("user" + randomHex()).withEmail(email).storeIn(tenantRunner,
				documents);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** The JSON form of the read of the access; the values must need no JSON escape. */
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

	/** An email in lower case that no other case uses. */
	private static String newEmail() {
		return "mail" + randomHex() + "@example.com";
	}

	private static String randomHex() {
		return HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	/** A connector key of the form of core that no connector has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/**
	 * An OpenCelium user who makes connectors.
	 *
	 * @param user       the stored and logged-in user
	 * @param username   its username
	 * @param invokerKey the invoker key of its invoker of the connector tests
	 */
	private record Owner(LoggedInUser user, String username, String invokerKey) {

		String sessionJwt() {
			return user.sessionJwt();
		}

	}

}
