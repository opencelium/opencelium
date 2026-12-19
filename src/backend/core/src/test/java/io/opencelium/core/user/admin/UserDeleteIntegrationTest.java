package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The delete of an OpenCelium user by a tenant admin: {@code DELETE /api/users/{id}} gives the status code 204 without
 * a body, with or without the query parameter {@code newOwner}, and the tenant holds the user document no more. After
 * the delete a refresh of a session of the deleted OpenCelium user gets 401, and a local login with its username and
 * its password gets the same response as a login with an unknown username: 401 {@code invalid-credentials}. The read
 * of its icon by another OpenCelium user gets 404, and the tenant keeps no icon of it. The tenant keeps no secret of its
 * TOTP secret or of a recovery code, for TOTP on and for a TOTP setup that it did not confirm, and the {@code sessions}
 * collection holds no session record of it. The sessions, the TOTP data, the secrets and the icon of each other
 * OpenCelium user stay. Core writes 1 log line for the delete, with the usernames of the deleted OpenCelium user, of the
 * new owner and of the sender. A locked OpenCelium user can be the new owner. In the self-host mode a sender with the
 * role {@code ADMIN} passes the permission rule, and the list of the OpenCelium users shows the deleted OpenCelium user
 * no more.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, and stores and logs in its own OpenCelium users.
 * The clock of the application is the real clock, so the TOTP code of a confirmation is the code of the real time, as
 * the authenticator app calculates it. The test reads the stored users, the session records, the secrets and the icons
 * of the tenant with the plain template.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class UserDeleteIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	/** The field of the user document with the username. */
	private static final String STORED_USERNAME = "username";

	private static final String SESSIONS = "sessions";

	/** The field of the session record with the user ID of the OpenCelium user of the session. */
	private static final String SESSION_USER_ID = "userId";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String ICONS = "icons";

	/** The start of the document ID of the icon of an OpenCelium user, before its user ID. */
	private static final String USER_ICON_ID_PREFIX = IconRequests.USERS + ":";

	private static final String INVALID_CREDENTIALS = "invalid-credentials";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UserDeleteIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void keepOnlyTheDefaultAdmin() {
		mongo.remove(new Query(where(STORED_USERNAME).ne(DEFAULT_ADMIN)), UserDocument.class);
	}

	@Test
	void deleteGivesStatus204WithoutABodyAndRemovesTheUserWhenTheSenderHasTheRoleAdminInTheSelfHostMode() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("ann", Roles.MEMBER);
		assertThat(idsInTheUserList(admin)).as("the user IDs of the list before the delete").contains(user.id());

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delete).bodyText().isEmpty();
		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document of the deleted user").isNull();
		assertThat(idsInTheUserList(admin)).as("the user IDs of the list after the delete").doesNotContain(user.id());
	}

	@Test
	void deleteGivesStatus204AndKeepsTheNewOwnerWhenTheNewOwnerIsALockedUser() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("cy", Roles.MEMBER);
		String newOwnerId = UserFixture.aUser(newUsername("dee"), newPassword())
			.withRoles(Roles.MEMBER)
			.locked()
			.storeIn(tenantRunner, documents)
			.id();
		UserDocument newOwnerBefore = storedUser(newOwnerId);

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id(), newOwnerId);

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document of the deleted user").isNull();
		assertThat(storedUser(newOwnerId)).as("the user document of the new owner").isEqualTo(newOwnerBefore);
	}

	@Test
	void deleteMakesTheRefreshOfASessionOfTheUserGetStatus401WhenAnAdminDeletesTheUser() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("eve", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String refreshToken = LoginRequests.refreshTokenOf(login);

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(LoginRequests.refresh(mvc, refreshToken)).as("the refresh of the session of the deleted user")
			.hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void deleteMakesALocalLoginWithTheUsernameFailAsALoginWithAnUnknownUsernameWhenAnAdminDeletesTheUser() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("fin", Roles.MEMBER);

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), user.password());
		MvcTestResult unknown = LoginRequests.logIn(mvc, newUsername("nobody"), user.password());
		LoginRequests.assertProblem(unknown, HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
	}

	@Test
	void deleteWritesOneLogLineWithTheUsernamesOfTheUserOfTheNewOwnerAndOfTheSenderWhenAnAdminDeletesAUser(
			CapturedOutput output) {
		Account adminAccount = storeAccount("admin", Roles.ADMIN);
		LoggedInUser admin = logIn(adminAccount);
		Account user = storeAccount("gil", Roles.MEMBER);
		Account newOwner = storeAccount("hal", Roles.MEMBER);
		int mark = output.getAll().length();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id(), newOwner.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(linesWith(output, mark, user.username())).as("the log lines with the username of the deleted user")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(newOwner.username(), adminAccount.username()));
	}

	@Test
	void deleteMakesTheReadOfTheIconOfTheUserGetStatus404AndRemovesTheIconWhenAnAdminDeletesTheUser() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("ida", Roles.MEMBER);
		IconRequests.setMyIcon(mvc, logIn(user).sessionJwt(), ImageFiles.png(32, 32));
		LoggedInUser reader = logIn(storeAccount("jo", Roles.MEMBER));
		assertThat(IconRequests.get(mvc, reader.sessionJwt(), IconRequests.USERS, user.id()))
			.as("the read of the icon before the delete")
			.hasStatusOk();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(IconRequests.get(mvc, reader.sessionJwt(), IconRequests.USERS, user.id()))
			.as("the read of the icon after the delete")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(iconsOf(user.id())).as("the stored icons of the deleted user").isZero();
	}

	@Test
	void deleteDeletesTheSecretsOfTheTotpSecretAndOfEachRecoveryCodeWhenTheUserHasTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("kim", Roles.MEMBER);
		LoginRequests.turnOnTotp(mvc, logIn(user).sessionJwt(), Instant.now());
		UserDocument.Totp totp = storedUser(user.id()).totp();
		assertThat(totp.recoveryCodes()).as("the recovery codes before the delete").isNotEmpty();
		List<String> secretIds = secretIdsOf(totp);
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the delete").containsAll(secretIds);

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(tenantSecretIds()).as("the secrets of the tenant after the delete")
			.doesNotContainAnyElementsOf(secretIds);
	}

	@Test
	void deleteDeletesTheSecretOfTheTotpSecretWhenTheUserHasAnUnconfirmedTotpSetup() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("lee", Roles.MEMBER);
		assertThat(LoginRequests.totpSetup(mvc, logIn(user).sessionJwt())).as("the TOTP setup").hasStatusOk();
		String secretId = storedUser(user.id()).totp().secret().id();
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the delete").contains(secretId);

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(tenantSecretIds()).as("the secrets of the tenant after the delete").doesNotContain(secretId);
	}

	@Test
	void deleteDeletesEachSessionRecordOfTheUserWhenAnAdminDeletesTheUser() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("max", Roles.MEMBER);
		logInWithTokens(user);
		logInWithTokens(user);
		assertThat(sessionsOf(user.id())).as("the session records of the user before the delete").isEqualTo(2);

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(sessionsOf(user.id())).as("the session records of the user after the delete").isZero();
	}

	@Test
	void deleteKeepsTheSessionsTheTotpDataAndTheIconOfAnotherUserWhenAnAdminDeletesAUser() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("ned", Roles.MEMBER);
		Account other = storeAccount("oz", Roles.MEMBER);
		String otherSessionJwt = logIn(other).sessionJwt();
		IconRequests.setMyIcon(mvc, otherSessionJwt, ImageFiles.png(32, 32));
		LoginRequests.turnOnTotp(mvc, otherSessionJwt, Instant.now());
		UserDocument otherBefore = storedUser(other.id());
		long otherSessions = sessionsOf(other.id());

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(other.id())).as("the user document of the other user").isEqualTo(otherBefore);
		assertThat(sessionsOf(other.id())).as("the session records of the other user").isEqualTo(otherSessions);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsAll(secretIdsOf(otherBefore.totp()));
		assertThat(iconsOf(other.id())).as("the stored icons of the other user").isOne();
	}

	/** The user IDs of the items of the list of the OpenCelium users that the admin reads. */
	private List<Object> idsInTheUserList(LoggedInUser admin) {
		return UserRequests.itemsOf(UserRequests.list(mvc, admin.sessionJwt())).stream().map(item -> item.get(ID))
			.toList();
	}

	/** The log lines after the mark that hold the text. */
	private static List<String> linesWith(CapturedOutput output, int mark, String text) {
		return output.getAll().substring(mark).lines().filter(line -> line.contains(text)).toList();
	}

	/** The number of the session records of the OpenCelium user. */
	private long sessionsOf(String userId) {
		return mongo.getCollection(SESSIONS).countDocuments(new Document(SESSION_USER_ID, userId));
	}

	/** The number of the stored icons of the OpenCelium user. */
	private long iconsOf(String userId) {
		return mongo.getCollection(ICONS).countDocuments(new Document("_id", USER_ICON_ID_PREFIX + userId));
	}

	/** The IDs of the secrets that the tenants keep. */
	private List<String> tenantSecretIds() {
		return mongo.getCollection(TENANT_SECRETS)
			.find()
			.map(secret -> String.valueOf(secret.get("_id")))
			.into(new ArrayList<>());
	}

	/** The IDs of the secrets of the TOTP data: the TOTP secret and each unused recovery code. */
	private static List<String> secretIdsOf(UserDocument.Totp totp) {
		List<String> ids = new ArrayList<>();
		ids.add(totp.secret().id());
		totp.recoveryCodes().forEach(reference -> ids.add(reference.id()));
		return ids;
	}

	/** The stored user document of the OpenCelium user. */
	private UserDocument storedUser(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored user %s", userId).isNotNull();
		return stored;
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN} only and logs it in with the local login. */
	private LoggedInUser logInANewAdmin() {
		return logIn(storeAccount("admin", Roles.ADMIN));
	}

	/** A successful local login of the OpenCelium user. */
	private LoggedInUser logIn(Account account) {
		return new LoggedInUser(account.id(), LoginRequests.sessionJwtOf(logInWithTokens(account)));
	}

	/** A successful local login of the OpenCelium user, with the session JWT and the refresh token of its session. */
	private MvcTestResult logInWithTokens(Account account) {
		MvcTestResult login = LoginRequests.logIn(mvc, account.username(), account.password());
		assertThat(login).as("the login of the user %s", account.id()).hasStatusOk();
		return login;
	}

	/**
	 * Stores a local OpenCelium user of the self-host tenant that is not locked, with the roles, and with a username and
	 * a password that no other case uses.
	 */
	private Account storeAccount(String prefix, String... roles) {
		String username = newUsername(prefix);
		String password = newPassword();
		UserDocument user = UserFixture.aUser(username, password).withRoles(roles).storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password);
	}

	/** A username that no other case uses, with the prefix. */
	private static String newUsername(String prefix) {
		return prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	private static String newPassword() {
		return "Pw-" + UUID.randomUUID();
	}

	/** A stored local OpenCelium user. */
	private record Account(String id, String username, String password) {

		@Override
		public String toString() {
			return "Account[id=" + id + "]";
		}

	}

}
