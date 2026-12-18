package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.mongodb.client.model.Filters;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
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
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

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
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.ID;
import static io.opencelium.core.testsupport.UserRequests.PASSWORD;
import static io.opencelium.core.testsupport.UserRequests.ROLES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The reset of the password of a local OpenCelium user by an admin: {@code POST /api/users/{id}/password-reset} without
 * a body gives the status code 200, the header {@code Cache-Control: no-store} and a body with only the field
 * {@code password}: a new generated password of 20 characters, each a letter A to Z or a to z, or a digit. The response
 * of the reset is the 1 response that shows the password: the list of the OpenCelium users does not show it, and the user
 * document holds no password. The OpenCelium user logs in with the new password, and no more with the old one or with
 * the password of an earlier reset.
 * <p>
 * The reset ends each session of the OpenCelium user, so that the refresh token of such a session gets
 * {@code session-ended}; the sessions of the admin and of each other OpenCelium user stay. It also ends each TOTP login
 * that the old password started: its TOTP challenge gets {@code totp-challenge-ended} with a correct TOTP code and with
 * a recovery code, and starts no session. The reset changes only the
 * password: the email, the roles, the lock state and the TOTP data stay, so a locked OpenCelium user stays locked, and a
 * login of an OpenCelium user with TOTP on still gives a TOTP challenge.
 * <p>
 * An OpenCelium user with an LDAP link or an OIDC link logs in at its directory or at its IdP, so its reset gets 409
 * {@code not-local-user} and changes nothing, also when such an OpenCelium user has a password hash. An
 * unknown user ID, also a text that is no user ID and the user ID of an OpenCelium user of another tenant, gets 404
 * {@code user-not-found}. The reset needs the rule "tenant admin" with the stored sender: a sender with the role
 * {@code MEMBER} only, and a sender whose stored user was locked or lost the role {@code ADMIN} after its login, get 403
 * {@code access-denied}; a sender that the database does not hold any more gets 401 without a body. A refused reset
 * changes nothing: the old password still logs in, and the session of the OpenCelium user stays. No refusal shows a
 * password.
 * <p>
 * Each reset writes 1 log line at the level INFO that names the admin and the OpenCelium user by user ID, without a
 * username, an email or a password; a refused reset writes no such line. No log line shows the generated password.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, and stores and logs in its own OpenCelium users.
 * The clock of the application is the real clock, so the TOTP code of a confirmation is the code of the real time. A
 * case changes or deletes the user document of the sender after its login with the plain template, as a change of
 * another admin leaves it. An OpenCelium user of another tenant is written with the plain template: in the self-host
 * mode the tenant runner runs no other tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PasswordResetIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String OTHER_TENANT = "tenant-a";

	private static final String USERS = "users";

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_ROLES = "roles";

	private static final String STORED_LOCKED = "locked";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String USER_NOT_FOUND = "user-not-found";

	private static final String NOT_LOCAL_USER = "not-local-user";

	private static final String INVALID_CREDENTIALS = "invalid-credentials";

	private static final String USER_LOCKED = "user-locked";

	private static final String SESSION_ENDED = "session-ended";

	private static final String TOTP_CHALLENGE_ENDED = "totp-challenge-ended";

	private static final String SESSIONS = "sessions";

	/** The field of the session record with the user ID of the OpenCelium user of the session. */
	private static final String SESSION_USER_ID = "userId";

	/** A time step of the TOTP codes. */
	private static final long TIME_STEP_SECONDS = 30;

	/** The form of a generated password: 20 characters, each a letter A to Z or a to z, or a digit. */
	private static final String GENERATED_PASSWORD = "[A-Za-z0-9]{20}";

	private static final String ISSUER = "https://idp.example.com/realms/oc";

	private static final String LDAP_DIRECTORY = "directory-1";

	private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, PasswordResetIntegrationTest.class, () -> dataDir);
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
	void resetPasswordGivesStatus200WithOnlyAGeneratedPasswordOf20LettersAndDigitsWhenTheUserIsLocal() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("kim", Roles.MEMBER);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatusOk();
		assertThat(UserRequests.fieldsOf(reset)).as("the fields of the response").containsOnlyKeys(PASSWORD);
		assertThat(UserRequests.passwordOf(reset)).as("the generated password").matches(GENERATED_PASSWORD);
	}

	@Test
	void resetPasswordGivesTheHeaderCacheControlNoStoreWhenTheResponseHasTheGeneratedPassword() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("lea", Roles.MEMBER);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatusOk();
		assertThat(reset.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).as("the header Cache-Control")
			.singleElement()
			.isEqualTo("no-store");
	}

	@Test
	void resetPasswordLetsTheUserLogInWithTheGeneratedPasswordAndNotWithTheOldPasswordWhenTheUserIsLocal() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("max", Roles.MEMBER);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatusOk();
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), UserRequests.passwordOf(reset));
		assertThat(login).as("the login with the generated password").hasStatusOk();
		assertThat(LoginRequests.me(mvc, LoginRequests.sessionJwtOf(login))).as("the current user of the new session")
			.bodyJson()
			.extractingPath("$." + ID)
			.isEqualTo(user.id());
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), user.password()), HttpStatus.UNAUTHORIZED,
				INVALID_CREDENTIALS);
	}

	@Test
	void resetPasswordLetsOnlyTheLastGeneratedPasswordLogInWhenAnAdminResetsThePasswordTwice() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("mia", Roles.MEMBER);
		MvcTestResult first = reset(admin, user.id());
		assertThat(first).as("the first reset").hasStatusOk();
		String firstPassword = UserRequests.passwordOf(first);

		MvcTestResult second = reset(admin, user.id());

		assertThat(second).hasStatusOk();
		String secondPassword = UserRequests.passwordOf(second);
		assertThat(secondPassword).as("the generated password of the second reset")
			.matches(GENERATED_PASSWORD)
			.isNotEqualTo(firstPassword);
		assertThat(LoginRequests.logIn(mvc, user.username(), secondPassword)).as("the login with the second password")
			.hasStatusOk();
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), firstPassword), HttpStatus.UNAUTHORIZED,
				INVALID_CREDENTIALS);
	}

	@Test
	void resetPasswordShowsThePasswordOnlyInItsOwnResponseWhenTheAdminListsTheUsersAfterIt() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("ned", Roles.MEMBER);
		MvcTestResult reset = reset(admin, user.id());
		assertThat(reset).as("the reset").hasStatusOk();
		String password = UserRequests.passwordOf(reset);

		MvcTestResult list = UserRequests.list(mvc, admin.sessionJwt());

		assertThat(list).hasStatusOk();
		assertThat(list).bodyText().as("the body of the list").doesNotContain(password);
		assertThat(UserRequests.itemsOf(list)).as("the items of the list")
			.allSatisfy(item -> assertThat(item).doesNotContainKey(PASSWORD));
		Document stored = mongo.getCollection(USERS).find(Filters.eq(STORED_USERNAME, user.username())).first();
		assertThat(stored).as("the user document of the user").isNotNull();
		assertThat(stored.toJson()).as("the user document of the user").doesNotContain(password);
	}

	@Test
	void resetPasswordEndsEachSessionOfTheUserWhenTheUserHasTwoSessions() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("ora", Roles.MEMBER);
		MvcTestResult first = logInWithTokens(user);
		MvcTestResult second = logInWithTokens(user);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatusOk();
		assertSessionEnded(first);
		assertSessionEnded(second);
	}

	@Test
	void resetPasswordKeepsTheSessionsOfTheAdminAndOfAnotherUserWhenItEndsTheSessionsOfTheUser() {
		Account adminAccount = storeAccount("admin", Roles.ADMIN);
		MvcTestResult adminLogin = logInWithTokens(adminAccount);
		Account user = storeAccount("pam", Roles.MEMBER);
		logInWithTokens(user);
		Account other = storeAccount("pat", Roles.MEMBER);
		MvcTestResult otherLogin = logInWithTokens(other);

		MvcTestResult reset = UserRequests.resetPassword(mvc, LoginRequests.sessionJwtOf(adminLogin), user.id());

		assertThat(reset).hasStatusOk();
		assertSessionOpen(adminLogin);
		assertSessionOpen(otherLogin);
	}

	@Test
	void resetPasswordKeepsTheEmailTheRolesAndTheLockStateWhenTheUserIsALockedAdmin() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("quy");
		String email = newEmail();
		UserDocument lockedAdmin = UserFixture.aUser(username, newPassword())
			.withEmail(email)
			.withRoles(Roles.ADMIN, Roles.MEMBER)
			.locked()
			.storeIn(tenantRunner, documents);

		MvcTestResult reset = reset(admin, lockedAdmin.id());

		assertThat(reset).hasStatusOk();
		UserDocument after = storedUser(lockedAdmin.id());
		assertThat(after.email()).as("the stored email").isEqualTo(email);
		assertThat(after.roles()).as("the stored roles").containsExactlyInAnyOrder(Roles.ADMIN, Roles.MEMBER);
		assertThat(after.locked()).as("the stored lock state").isTrue();
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, username, UserRequests.passwordOf(reset)),
				HttpStatus.FORBIDDEN, USER_LOCKED);
	}

	@Test
	void resetPasswordKeepsTheTotpDataSoThatTheLoginGivesATotpChallengeWhenTheUserHasTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("ray", Roles.MEMBER);
		LoginRequests.turnOnTotp(mvc, logIn(user).sessionJwt(), Instant.now());
		UserDocument.Totp before = storedUser(user.id()).totp();
		assertThat(before).as("the TOTP data before the reset").isNotNull();
		assertThat(before.state()).as("the TOTP state before the reset").isEqualTo(TotpState.ON);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatusOk();
		assertThat(storedUser(user.id()).totp()).as("the TOTP data after the reset").isEqualTo(before);
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), UserRequests.passwordOf(reset));
		assertThat(login).as("the login with the generated password").hasStatusOk();
		assertThat(LoginRequests.totpChallengeOf(login)).as("the TOTP challenge").isNotBlank();
		assertThat(login).bodyJson().doesNotHavePath("$.sessionJwt").doesNotHavePath("$.refreshToken");
	}

	/**
	 * The TOTP code of the case is the code of the time step after the one of the confirmation: core did not accept it
	 * yet, and it is in the window of core also when the test crosses the end of a time step. The TOTP login of the new
	 * password accepts it, so the refused TOTP logins of the old password fail only because their TOTP challenges ended.
	 */
	@Test
	void resetPasswordEndsEachTotpLoginThatTheOldPasswordStartedWhenTheUserHasTotpOn() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("nia", Roles.MEMBER);
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc, logIn(user).sessionJwt(),
				Instant.now());
		String totpCode = TotpFixture.code(totpData.totpSecret(), Instant.now().plusSeconds(TIME_STEP_SECONDS));
		String challengeForTheTotpCode = totpChallengeOfALogin(user, user.password());
		String challengeForTheRecoveryCode = totpChallengeOfALogin(user, user.password());
		assertThat(sessionsOf(user)).as("the session records of the user before the reset").isPositive();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatusOk();
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, challengeForTheTotpCode, totpCode),
				HttpStatus.UNAUTHORIZED, TOTP_CHALLENGE_ENDED);
		LoginRequests.assertProblem(
				LoginRequests.totpLogin(mvc, challengeForTheRecoveryCode, totpData.recoveryCodes().getFirst()),
				HttpStatus.UNAUTHORIZED, TOTP_CHALLENGE_ENDED);
		assertThat(sessionsOf(user)).as("the session records of the user").isZero();
		String challengeOfTheNewPassword = totpChallengeOfALogin(user, UserRequests.passwordOf(reset));
		assertThat(LoginRequests.totpLogin(mvc, challengeOfTheNewPassword, totpCode))
			.as("the TOTP login of the new password with the same TOTP code")
			.hasStatusOk();
	}

	@Test
	void resetPasswordGivesStatus409NotLocalUserAndChangesNothingWhenTheUserHasAnLdapLinkAndAPasswordHash() {
		LoggedInUser admin = logInANewAdmin();
		UserDocument ldapUser = storeLdapUserWithPasswordHash("rae", PASSWORD_ENCODER.encode(newPassword()));
		UserDocument before = storedUser(ldapUser.id());
		assertThat(before.passwordHash()).as("the stored password hash before the reset").isNotNull();

		MvcTestResult reset = reset(admin, ldapUser.id());

		assertRefused(reset, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(storedUser(ldapUser.id())).as("the stored user").isEqualTo(before);
	}

	@Test
	void resetPasswordGivesStatus409NotLocalUserAndChangesNothingWhenTheUserHasAnLdapLink() {
		LoggedInUser admin = logInANewAdmin();
		UserDocument ldapUser = storeLdapUser("sue");
		UserDocument before = storedUser(ldapUser.id());

		MvcTestResult reset = reset(admin, ldapUser.id());

		assertRefused(reset, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(storedUser(ldapUser.id())).as("the stored user").isEqualTo(before);
	}

	@Test
	void resetPasswordGivesStatus409NotLocalUserAndChangesNothingWhenTheUserHasAnOidcLinkAndNoPassword() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("tom");
		UserDocument oidcUser = UserFixture.aUserWithoutPassword(username)
			.withRoles(Roles.MEMBER)
			.withOidcLink(ISSUER, "subject-of-" + username)
			.storeIn(tenantRunner, documents);
		UserDocument before = storedUser(oidcUser.id());

		MvcTestResult reset = reset(admin, oidcUser.id());

		assertRefused(reset, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(storedUser(oidcUser.id())).as("the stored user").isEqualTo(before);
	}

	@Test
	void resetPasswordGivesStatus409NotLocalUserAndKeepsThePasswordAndTheSessionWhenTheUserHasAnOidcLinkAndAPassword() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("uma");
		String password = newPassword();
		UserDocument oidcUser = UserFixture.aUser(username, password)
			.withRoles(Roles.MEMBER)
			.withOidcLink(ISSUER, "subject-of-" + username)
			.storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of the user with an OIDC link and a password").hasStatusOk();
		UserDocument before = storedUser(oidcUser.id());

		MvcTestResult reset = reset(admin, oidcUser.id());

		assertRefused(reset, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(storedUser(oidcUser.id())).as("the stored user").isEqualTo(before);
		assertSessionOpen(login);
		assertThat(LoginRequests.logIn(mvc, username, password)).as("the login with the password of the user")
			.hasStatusOk();
	}

	@ParameterizedTest
	@ValueSource(strings = { "0123456789abcdef01234567", "not-a-user-id" })
	void resetPasswordGivesStatus404UserNotFoundWhenNoUserOfTheTenantHasTheId(String userId) {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult reset = reset(admin, userId);

		assertRefused(reset, HttpStatus.NOT_FOUND, USER_NOT_FOUND);
	}

	@Test
	void resetPasswordGivesStatus404UserNotFoundAndChangesNothingWhenTheUserIsOfAnotherTenant() {
		LoggedInUser admin = logInANewAdmin();
		UserDocument otherTenantUser = mongo.insert(new UserDocument(null, OTHER_TENANT, newUsername("val"), newEmail(),
				PASSWORD_ENCODER.encode(newPassword()), Set.of(Roles.MEMBER), false, Instant.now()));
		UserDocument before = mongo.findById(otherTenantUser.id(), UserDocument.class);
		assertThat(before).as("the user of the other tenant").isNotNull();

		MvcTestResult reset = reset(admin, otherTenantUser.id());

		assertRefused(reset, HttpStatus.NOT_FOUND, USER_NOT_FOUND);
		assertThat(mongo.findById(otherTenantUser.id(), UserDocument.class)).as("the user of the other tenant")
			.isEqualTo(before);
	}

	@Test
	void resetPasswordGivesStatus403AccessDeniedAndChangesNothingWhenTheSenderHasTheRoleMemberOnly() {
		LoggedInUser member = logIn(storeAccount("wes", Roles.MEMBER));
		Account user = storeAccount("xan", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult reset = reset(member, user.id());

		assertRefused(reset, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNothingChanged(user, before, login);
	}

	@Test
	void resetPasswordGivesStatus403AccessDeniedAndChangesNothingWhenTheStoredSenderIsLockedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("yul", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());
		changeStoredUser(admin, new Update().set(STORED_LOCKED, true));
		assertSessionJwtHoldsTheAdminRole(admin);

		MvcTestResult reset = reset(admin, user.id());

		assertRefused(reset, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNothingChanged(user, before, login);
	}

	@Test
	void resetPasswordGivesStatus403AccessDeniedAndChangesNothingWhenTheStoredSenderLostTheRoleAdminAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("yva", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());
		changeStoredUser(admin, new Update().set(STORED_ROLES, List.of(Roles.MEMBER)));
		assertSessionJwtHoldsTheAdminRole(admin);

		MvcTestResult reset = reset(admin, user.id());

		assertRefused(reset, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNothingChanged(user, before, login);
	}

	@Test
	void resetPasswordGivesStatus401WithoutABodyAndChangesNothingWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("zed", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(admin.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(reset).bodyText().isEmpty();
		assertNothingChanged(user, before, login);
	}

	@Test
	void resetPasswordWritesOneInfoLineWithTheUserIdsAndNoUsernameEmailOrPasswordWhenAnAdminResetsAPassword(
			CapturedOutput output) {
		Account adminAccount = storeAccount("admin", Roles.ADMIN);
		LoggedInUser admin = logIn(adminAccount);
		Account user = storeAccount("yin", Roles.MEMBER);
		int mark = output.getAll().length();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatusOk();
		String password = UserRequests.passwordOf(reset);
		assertThat(linesWith(output, mark, user.id())).as("the log lines with the user ID of the user")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", admin.userId())
				.doesNotContain(user.username(), user.email(), password, adminAccount.username(),
						adminAccount.email()));
	}

	@Test
	void resetPasswordWritesNoPasswordToTheLogWhenTheUserLogsInWithTheGeneratedPassword(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("zak", Roles.MEMBER);
		MvcTestResult reset = reset(admin, user.id());
		assertThat(reset).as("the reset").hasStatusOk();
		String password = UserRequests.passwordOf(reset);

		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), password);

		assertThat(login).as("the login with the generated password").hasStatusOk();
		assertThat(output.getAll()).as("the log").doesNotContain(password);
	}

	@Test
	void resetPasswordWritesNoResetLineWhenItRefusesTheReset(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		UserDocument ldapUser = storeLdapUser("abe");
		int mark = output.getAll().length();

		MvcTestResult reset = reset(admin, ldapUser.id());

		assertRefused(reset, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(linesWith(output, mark, ldapUser.id())).as("the log lines with the user ID of the user").isEmpty();
	}

	/** A reset of the password of the OpenCelium user, with the session JWT of the sender. */
	private MvcTestResult reset(LoggedInUser sender, String userId) {
		return UserRequests.resetPassword(mvc, sender.sessionJwt(), userId);
	}

	/** The response is the error in the problem-details form, and it shows no password. */
	private static void assertRefused(MvcTestResult reset, HttpStatus status, String code) {
		LoginRequests.assertProblem(reset, status, code);
		assertThat(reset).bodyJson().doesNotHavePath("$." + PASSWORD);
	}

	/** The refresh token of the login gets {@code session-ended}. */
	private void assertSessionEnded(MvcTestResult login) {
		LoginRequests.assertProblem(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(login)),
				HttpStatus.UNAUTHORIZED, SESSION_ENDED);
	}

	/** The refresh token of the login gives new tokens. */
	private void assertSessionOpen(MvcTestResult login) {
		assertThat(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(login))).as("the refresh of the session")
			.hasStatusOk();
	}

	/**
	 * The user document of the OpenCelium user is the one before, the session of the login stays, and the old password
	 * still logs in.
	 */
	private void assertNothingChanged(Account user, UserDocument before, MvcTestResult login) {
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
		assertSessionOpen(login);
		assertThat(LoginRequests.logIn(mvc, user.username(), user.password())).as("the login with the old password")
			.hasStatusOk();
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

	/** The log lines after the mark that hold the text. */
	private static List<String> linesWith(CapturedOutput output, int mark, String text) {
		return output.getAll().substring(mark).lines().filter(line -> line.contains(text)).toList();
	}

	/** The stored user document of the OpenCelium user. */
	private UserDocument storedUser(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored user %s", userId).isNotNull();
		return stored;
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
	 * Stores an OpenCelium user of the self-host tenant with an LDAP link and no password in core, as an LDAP login
	 * keeps it.
	 */
	private UserDocument storeLdapUser(String prefix) {
		return storeLdapUserWithPasswordHash(prefix, null);
	}

	/**
	 * Stores an OpenCelium user of the self-host tenant with an LDAP link and the password hash.
	 *
	 * @param passwordHash the password hash, or {@code null} for a user without a password in core
	 */
	private UserDocument storeLdapUserWithPasswordHash(String prefix, String passwordHash) {
		String username = newUsername(prefix);
		UserDocument user = new UserDocument(null, TenantId.SELF_HOST.value(), username, newEmail(), passwordHash,
				Set.of(Roles.MEMBER), false, Instant.now(), List.of(), null,
				new UserDocument.LdapLink(LDAP_DIRECTORY, "uid=" + username + ",ou=people,dc=example,dc=com"));
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> documents.insert(user));
	}

	/** The number of the session records of the OpenCelium user. */
	private long sessionsOf(Account user) {
		return mongo.getCollection(SESSIONS).countDocuments(new Document(SESSION_USER_ID, user.id()));
	}

	/** The TOTP challenge of a login of the OpenCelium user with TOTP on and the password. */
	private String totpChallengeOfALogin(Account user, String password) {
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), password);
		assertThat(login).as("the login of the user %s with the password", user.id()).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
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

}
