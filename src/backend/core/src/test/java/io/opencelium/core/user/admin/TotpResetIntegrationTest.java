package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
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
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.ID;
import static io.opencelium.core.testsupport.UserRequests.ROLES;
import static io.opencelium.core.testsupport.UserRequests.TOTP_ON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The reset of the TOTP data of an OpenCelium user by an admin: {@code DELETE /api/users/{id}/totp} gives the status
 * code 204 without a body. Core deletes the TOTP data of the user document, for TOTP on and for a TOTP setup that the
 * OpenCelium user did not confirm, and the tenant keeps no secret of the TOTP secret or of a recovery code of the
 * OpenCelium user. After the reset the list of the OpenCelium users and the current user show TOTP off, the next local
 * login with the password alone gives the 2 tokens and no TOTP challenge, and the OpenCelium user can start a new TOTP
 * setup. With a password reset of the same OpenCelium user, the login with the generated password alone gives the 2
 * tokens, and the refresh token of the session before the resets gets {@code session-ended}.
 * <p>
 * The reset changes nothing else: the password, the email, the roles, the lock state, the sessions of the OpenCelium
 * user, and the TOTP data and the secrets of each other OpenCelium user stay. An OpenCelium user without TOTP data, also
 * one with an LDAP link, gets 204, nothing changes, and core writes no log line for it. An unknown user ID, also a text
 * that is no user ID and the user ID of an OpenCelium user of another tenant, gets 404 {@code user-not-found}. The reset
 * needs the rule "tenant admin" with the stored sender: a sender with the role {@code MEMBER} only, and a sender whose
 * stored user was locked or lost the role {@code ADMIN} after its login, get 403 {@code access-denied}; a sender that the
 * database does not hold any more gets 401 without a body. After a refusal the TOTP data and their secrets stay. Each
 * reset of TOTP data writes 1 log line at the level INFO that names the admin and the OpenCelium user by user ID,
 * without a username or an email.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, and stores and logs in its own OpenCelium users.
 * The clock of the application is the real clock, so the TOTP code of a confirmation is the code of the real time, as
 * the authenticator app calculates it. The test reads the stored users and the secrets of the tenant with the plain
 * template. It changes or deletes the user document of the sender after its login with it, as a change of another admin
 * leaves it, and writes an OpenCelium user of another tenant with it: in the self-host mode the tenant runner runs no
 * other tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class TotpResetIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String OTHER_TENANT = "tenant-a";

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_ROLES = "roles";

	private static final String STORED_LOCKED = "locked";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String USER_NOT_FOUND = "user-not-found";

	private static final String SESSION_ENDED = "session-ended";

	private static final String TOTP_ON_ERROR = "totp-on";

	private static final String LDAP_DIRECTORY = "directory-1";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpResetIntegrationTest.class, () -> dataDir);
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
	void resetTotpGivesStatus204WithoutABodyWhenTheUserHasTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("ann");

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(reset).bodyText().isEmpty();
	}

	@Test
	void resetTotpDeletesTheTotpDataAndTheSecretsOfTheTotpSecretAndOfEachRecoveryCodeWhenTheUserHasTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("bob");
		UserDocument before = storedUser(user.id());
		assertThat(before.totp().recoveryCodes()).as("the recovery codes before the reset").isNotEmpty();
		List<String> totpSecretIds = secretIdsOf(before.totp());
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the reset").containsAll(totpSecretIds);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		UserDocument after = storedUser(user.id());
		assertThat(after.totp()).as("the TOTP data of the user document").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant after the reset")
			.doesNotContainAnyElementsOf(totpSecretIds);
		assertThat(after).as("the other fields of the user document")
			.usingRecursiveComparison()
			.ignoringFields("totp")
			.isEqualTo(before);
	}

	@Test
	void resetTotpLetsTheNextLoginGiveTheTwoTokensWithThePasswordAloneWhenTheUserHasTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("cat");
		MvcTestResult loginBefore = LoginRequests.logIn(mvc, user.username(), user.password());
		assertThat(LoginRequests.totpChallengeOf(loginBefore)).as("the TOTP challenge of a login before the reset")
			.isNotBlank();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), user.password());
		assertThat(login).as("the login after the reset").hasStatusOk();
		assertThat(login).bodyJson()
			.hasPath("$.sessionJwt")
			.hasPath("$.refreshToken")
			.doesNotHavePath("$.totpChallenge");
		assertThat(LoginRequests.me(mvc, LoginRequests.sessionJwtOf(login))).as("the current user of the new session")
			.bodyJson()
			.extractingPath("$." + ID)
			.isEqualTo(user.id());
	}

	@Test
	void resetTotpGivesTotpOffInTheUserListAndInTheCurrentUserWhenTheUserHasTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("dan");
		assertThat(listItemOf(admin, user.id())).as("the list item of the user before the reset")
			.containsEntry(TOTP_ON, true);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(listItemOf(admin, user.id())).as("the list item of the user after the reset")
			.containsEntry(TOTP_ON, false);
		MvcTestResult me = LoginRequests.me(mvc, user.sessionJwt());
		assertThat(me).as("the current user").hasStatusOk();
		assertThat(LoginRequests.totpOnOf(me)).as("TOTP of the current user").isFalse();
	}

	@Test
	void resetTotpLetsTheUserStartANewTotpSetupWhenTheUserHasTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("eli");
		LoginRequests.assertProblem(LoginRequests.totpSetup(mvc, user.sessionJwt()), HttpStatus.CONFLICT,
				TOTP_ON_ERROR);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult setup = LoginRequests.totpSetup(mvc, user.sessionJwt());
		assertThat(setup).as("the TOTP setup after the reset").hasStatusOk();
		assertThat(LoginRequests.totpSecretOf(setup)).as("the TOTP secret of the new setup")
			.isNotEqualTo(user.totpSecret());
	}

	@Test
	void resetTotpDeletesTheSetupAndTheSecretOfItsTotpSecretWhenTheUserHasAnUnconfirmedSetup() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("fay", Roles.MEMBER);
		assertThat(LoginRequests.totpSetup(mvc, logIn(user).sessionJwt())).as("the TOTP setup").hasStatusOk();
		UserDocument.Totp setup = storedUser(user.id()).totp();
		assertThat(setup).as("the TOTP data of the setup").isNotNull();
		assertThat(setup.state()).as("the TOTP state of the setup").isEqualTo(TotpState.SETUP);
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the reset").contains(setup.secret().id());

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(user.id()).totp()).as("the TOTP data of the user document").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant after the reset")
			.doesNotContain(setup.secret().id());
	}

	@Test
	void resetTotpKeepsTheTotpDataAndTheSecretsOfAnotherUserWhenAnAdminResetsTheTotpDataOfAUser() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("gus");
		TotpUser other = storeUserWithTotpOn("hal");
		UserDocument.Totp totpOfOther = storedUser(other.id()).totp();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(other.id()).totp()).as("the TOTP data of the other user").isEqualTo(totpOfOther);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsAll(secretIdsOf(totpOfOther));
		MvcTestResult login = LoginRequests.logIn(mvc, other.username(), other.password());
		assertThat(LoginRequests.totpChallengeOf(login)).as("the TOTP challenge of a login of the other user")
			.isNotBlank();
	}

	@Test
	void resetTotpKeepsTheSessionsOfTheUserWhenAnAdminResetsItsTotpData() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("ida");

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(LoginRequests.refresh(mvc, user.refreshToken())).as("the refresh of the session of the user")
			.hasStatusOk();
	}

	@Test
	void resetTotpLetsTheGeneratedPasswordAloneLogInWhenAnAdminAlsoResetsThePasswordOfAUserWithTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("jem");
		MvcTestResult passwordReset = UserRequests.resetPassword(mvc, admin.sessionJwt(), user.id());
		assertThat(passwordReset).as("the password reset").hasStatusOk();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		LoginRequests.assertProblem(LoginRequests.refresh(mvc, user.refreshToken()), HttpStatus.UNAUTHORIZED,
				SESSION_ENDED);
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), UserRequests.passwordOf(passwordReset));
		assertThat(login).as("the login with the generated password").hasStatusOk();
		assertThat(login).bodyJson()
			.hasPath("$.sessionJwt")
			.hasPath("$.refreshToken")
			.doesNotHavePath("$.totpChallenge");
	}

	@Test
	void resetTotpGivesStatus204AndChangesNothingAndWritesNoLogLineWhenTheUserHasNoTotpData(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("kai", Roles.MEMBER);
		UserDocument before = storedUser(user.id());
		int mark = output.getAll().length();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(reset).bodyText().isEmpty();
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
		assertThat(linesWith(output, mark, user.id())).as("the log lines with the user ID of the user").isEmpty();
	}

	@Test
	void resetTotpGivesStatus204AndChangesNothingAndWritesNoLogLineWhenTheUserHasAnLdapLink(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		UserDocument ldapUser = storeLdapUser("lou");
		UserDocument before = storedUser(ldapUser.id());
		int mark = output.getAll().length();

		MvcTestResult reset = reset(admin, ldapUser.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(ldapUser.id())).as("the stored user").isEqualTo(before);
		assertThat(linesWith(output, mark, ldapUser.id())).as("the log lines with the user ID of the user").isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "0123456789abcdef01234567", "not-a-user-id" })
	void resetTotpGivesStatus404UserNotFoundWhenNoUserOfTheTenantHasTheId(String userId) {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult reset = reset(admin, userId);

		LoginRequests.assertProblem(reset, HttpStatus.NOT_FOUND, USER_NOT_FOUND);
	}

	@Test
	void resetTotpGivesStatus404UserNotFoundAndKeepsTheTotpDataWhenTheUserIsOfAnotherTenant() {
		LoggedInUser admin = logInANewAdmin();
		UserDocument otherTenantUser = mongo.insert(new UserDocument(null, OTHER_TENANT, newUsername("max"), null, null,
				Set.of(Roles.MEMBER), false, Instant.now(), List.of(),
				new UserDocument.Totp(TotpState.ON,
						new SecretReference(TenantId.of(OTHER_TENANT), "totp-secret-of-the-other-tenant"), List.of(),
						0L)));
		UserDocument before = mongo.findById(otherTenantUser.id(), UserDocument.class);
		assertThat(before).as("the user of the other tenant").isNotNull();

		MvcTestResult reset = reset(admin, otherTenantUser.id());

		LoginRequests.assertProblem(reset, HttpStatus.NOT_FOUND, USER_NOT_FOUND);
		assertThat(mongo.findById(otherTenantUser.id(), UserDocument.class)).as("the user of the other tenant")
			.isEqualTo(before);
	}

	@Test
	void resetTotpGivesStatus403AccessDeniedAndKeepsTheTotpDataWhenTheSenderHasTheRoleMemberOnly() {
		LoggedInUser member = logIn(storeAccount("ned", Roles.MEMBER));
		TotpUser user = storeUserWithTotpOn("ora");
		UserDocument.Totp before = storedUser(user.id()).totp();

		MvcTestResult reset = reset(member, user.id());

		LoginRequests.assertProblem(reset, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertTotpKept(user, before);
	}

	@Test
	void resetTotpGivesStatus403AccessDeniedAndKeepsTheTotpDataWhenTheStoredSenderIsLockedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("pia");
		UserDocument.Totp before = storedUser(user.id()).totp();
		changeStoredUser(admin, new Update().set(STORED_LOCKED, true));
		assertSessionJwtHoldsTheAdminRole(admin);

		MvcTestResult reset = reset(admin, user.id());

		LoginRequests.assertProblem(reset, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertTotpKept(user, before);
	}

	@Test
	void resetTotpGivesStatus403AccessDeniedAndKeepsTheTotpDataWhenTheStoredSenderLostTheRoleAdminAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("quy");
		UserDocument.Totp before = storedUser(user.id()).totp();
		changeStoredUser(admin, new Update().set(STORED_ROLES, List.of(Roles.MEMBER)));
		assertSessionJwtHoldsTheAdminRole(admin);

		MvcTestResult reset = reset(admin, user.id());

		LoginRequests.assertProblem(reset, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertTotpKept(user, before);
	}

	@Test
	void resetTotpGivesStatus401WithoutABodyAndKeepsTheTotpDataWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		TotpUser user = storeUserWithTotpOn("rex");
		UserDocument.Totp before = storedUser(user.id()).totp();
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(admin.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(reset).bodyText().isEmpty();
		assertTotpKept(user, before);
	}

	@Test
	void resetTotpWritesOneInfoLineWithTheUserIdsAndNoUsernameOrEmailWhenAnAdminResetsTheTotpData(
			CapturedOutput output) {
		Account adminAccount = storeAccount("admin", Roles.ADMIN);
		LoggedInUser admin = logIn(adminAccount);
		TotpUser user = storeUserWithTotpOn("pam");
		int mark = output.getAll().length();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(linesWith(output, mark, user.id())).as("the log lines with the user ID of the user")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", admin.userId())
				.doesNotContain(user.username(), user.account().email(), adminAccount.username(),
						adminAccount.email()));
	}

	/** A reset of the TOTP data of the OpenCelium user, with the session JWT of the sender. */
	private MvcTestResult reset(LoggedInUser sender, String userId) {
		return UserRequests.resetTotp(mvc, sender.sessionJwt(), userId);
	}

	/**
	 * The user document of the OpenCelium user holds the TOTP data that the case read before, and the tenant keeps the
	 * secret of the TOTP secret and of each recovery code of these TOTP data.
	 */
	private void assertTotpKept(TotpUser user, UserDocument.Totp before) {
		assertThat(storedUser(user.id()).totp()).as("the TOTP data of the user").isEqualTo(before);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsAll(secretIdsOf(before));
	}

	/** Changes the user document of the sender after its login, as a change of another admin leaves it. */
	private void changeStoredUser(LoggedInUser sender, Update update) {
		UpdateResult result = mongo.updateFirst(new Query(where("_id").is(sender.userId())), update,
				UserDocument.class);
		assertThat(result.getMatchedCount()).as("the changed user documents").isEqualTo(1);
	}

	/** The session JWT of the sender still holds the role {@code ADMIN}, so only the stored sender can refuse it. */
	private void assertSessionJwtHoldsTheAdminRole(LoggedInUser sender) {
		MvcTestResult me = LoginRequests.me(mvc, sender.sessionJwt());
		assertThat(me).as("the read of the current user").hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$." + ROLES).asArray().contains(Roles.ADMIN);
	}

	/** The item of the OpenCelium user in the list of the OpenCelium users that the admin reads. */
	private Map<String, Object> listItemOf(LoggedInUser admin, String userId) {
		return UserRequests.itemsOf(UserRequests.list(mvc, admin.sessionJwt()))
			.stream()
			.filter(item -> userId.equals(item.get(ID)))
			.findFirst()
			.orElseThrow(() -> new AssertionError("The list has no item of the user " + userId + "."));
	}

	/** The log lines after the mark that hold the text. */
	private static List<String> linesWith(CapturedOutput output, int mark, String text) {
		return output.getAll().substring(mark).lines().filter(line -> line.contains(text)).toList();
	}

	/** The IDs of the secrets of the TOTP data: the TOTP secret and each recovery code. */
	private static List<String> secretIdsOf(UserDocument.Totp totp) {
		List<String> ids = new ArrayList<>();
		ids.add(totp.secret().id());
		totp.recoveryCodes().forEach(reference -> ids.add(reference.id()));
		return ids;
	}

	/** The IDs of the secrets that the tenants keep. */
	private List<String> tenantSecretIds() {
		return mongo.getCollection(TENANT_SECRETS)
			.find()
			.map(secret -> String.valueOf(secret.get("_id")))
			.into(new ArrayList<>());
	}

	/** The stored user document of the OpenCelium user. */
	private UserDocument storedUser(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored user %s", userId).isNotNull();
		return stored;
	}

	/**
	 * Stores a local OpenCelium user with the role {@code MEMBER}, logs it in, and turns on TOTP for it with the TOTP
	 * code that the authenticator app shows at the real time. The session of the login before TOTP stays open.
	 */
	private TotpUser storeUserWithTotpOn(String prefix) {
		Account account = storeAccount(prefix, Roles.MEMBER);
		MvcTestResult login = logInWithTokens(account);
		String sessionJwt = LoginRequests.sessionJwtOf(login);
		String totpSecret = LoginRequests.turnOnTotpAndKeepTheSecret(mvc, sessionJwt, Instant.now());
		UserDocument.Totp totp = storedUser(account.id()).totp();
		assertThat(totp).as("the TOTP data of the user %s", account.id()).isNotNull();
		assertThat(totp.state()).as("the TOTP state of the user %s", account.id()).isEqualTo(TotpState.ON);
		return new TotpUser(account, totpSecret, sessionJwt, LoginRequests.refreshTokenOf(login));
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN} and logs it in with the local login. */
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
	 * Stores a local OpenCelium user of the self-host tenant that is not locked, with the roles, and with a username, an
	 * email and a password that no other case uses.
	 */
	private Account storeAccount(String prefix, String... roles) {
		String username = newUsername(prefix);
		String email = newEmail();
		String password = newPassword();
		UserDocument user = UserFixture.aUser(username, password)
			.withEmail(email)
			.withRoles(roles)
			.storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password, email);
	}

	/**
	 * Stores an OpenCelium user of the self-host tenant with an LDAP link, no password in core and no TOTP data, as an
	 * LDAP login keeps it.
	 */
	private UserDocument storeLdapUser(String prefix) {
		String username = newUsername(prefix);
		UserDocument user = new UserDocument(null, TenantId.SELF_HOST.value(), username, newEmail(), null,
				Set.of(Roles.MEMBER), false, Instant.now(), List.of(), null,
				new UserDocument.LdapLink(LDAP_DIRECTORY, "uid=" + username + ",ou=people,dc=example,dc=com"));
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> documents.insert(user));
	}

	/** A username that no other case uses, with the prefix. */
	private static String newUsername(String prefix) {
		return prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	/** An email in lower case that no other case uses. */
	private static String newEmail() {
		return newUsername("mail") + "@example.com";
	}

	private static String newPassword() {
		return "Pw-" + UUID.randomUUID();
	}

	/**
	 * A stored local OpenCelium user.
	 *
	 * @param id    the user ID
	 * @param email the stored email in lower case
	 */
	private record Account(String id, String username, String password, String email) {

		@Override
		public String toString() {
			return "Account[id=" + id + "]";
		}

	}

	/**
	 * A stored local OpenCelium user with TOTP on, and the 2 tokens of the session of its login before TOTP was on.
	 *
	 * @param totpSecret the Base32 text of the TOTP secret of the setup
	 */
	private record TotpUser(Account account, String totpSecret, String sessionJwt, String refreshToken) {

		String id() {
			return account.id();
		}

		String username() {
			return account.username();
		}

		String password() {
			return account.password();
		}

		@Override
		public String toString() {
			return "TotpUser[id=" + account.id() + "]";
		}

	}

}
