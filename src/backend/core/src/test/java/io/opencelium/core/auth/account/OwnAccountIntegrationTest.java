package io.opencelium.core.auth.account;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Stream;

import com.mongodb.client.model.Filters;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.CURRENT_PASSWORD;
import static io.opencelium.core.testsupport.UserRequests.EMAIL;
import static io.opencelium.core.testsupport.UserRequests.ID;
import static io.opencelium.core.testsupport.UserRequests.NEW_PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * A local OpenCelium user changes its own password with {@code PUT /api/users/me/password} and its own email with
 * {@code PUT /api/users/me/email}. Each change needs a session JWT and no role, and the current password of the user in
 * the body. A successful change gives the status code 204 and no body.
 * <p>
 * <b>The password.</b> The body has the fields {@code currentPassword} and {@code newPassword}. After the change the
 * user logs in with the new password and no more with the old one. The change keeps the session of the request and ends
 * each other session of the user: the refresh token of the request refreshes, and the refresh token of another session
 * gets {@code session-ended}. It also ends each TOTP login that the old password started: its TOTP challenge gets
 * {@code totp-challenge-ended}. The sessions of other OpenCelium users stay. The change writes only the password hash:
 * the email, the roles, the lock state and the TOTP data stay. A new password must have 12 characters or more and 72
 * bytes or less in UTF-8, where a character is a Unicode code point; else the change gets 400
 * {@code invalid-password}.
 * <p>
 * <b>The email.</b> The body has the fields {@code currentPassword} and {@code email}; the email is required. Core
 * keeps the email in lower case, and the user then logs in with it. An email change ends no session. The own email of
 * the user in another letter case is accepted. An email without the form of an email (1 {@code @} with a character
 * before it and after it, no whitespace, no control character) gets 400 {@code invalid-email}. An email that another
 * OpenCelium user has as its email, in any letter case, or as its username gets 409 {@code email-taken}. Core examines
 * the current password before it looks for another user with the email, so that no request without the password finds
 * out which emails exist.
 * <p>
 * <b>The refusals of the 2 changes.</b> A wrong current password gets 400 {@code invalid-credentials}, not 401, because
 * a 401 means a session JWT that is not valid. A body that is not JSON, that lacks a field, or that has a current
 * password or a new password longer than 256 characters gets 400 {@code bad-request}; the email has no such limit. Each
 * change needs no role: a local user without a role changes its own password and its own email. A user with an LDAP
 * link or an OIDC link gets 409 {@code not-local-user}, also when it has a password hash. A locked user gets 403
 * {@code access-denied}. A user that does not exist any more and a request without a session JWT get 401 without a
 * body. A refused change changes nothing: the user document stays, the old password still logs in, and no session ends.
 * No log line shows the current password, the new password or the new email.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, and stores and logs in its own OpenCelium users.
 * The clock of the application is the real clock, so the TOTP code of a confirmation is the code of the real time. A
 * case changes or deletes the user document of the sender after its login with the plain template. An OpenCelium user
 * that no local login logs in, for example a user with an LDAP link, gets a session JWT from the fixture.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
@ExtendWith(OutputCaptureExtension.class)
class OwnAccountIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String USERS = "users";

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_EMAIL = "email";

	private static final String STORED_LOCKED = "locked";

	private static final String STORED_PASSWORD_HASH = "passwordHash";

	private static final String BAD_REQUEST = "bad-request";

	private static final String INVALID_PASSWORD = "invalid-password";

	private static final String INVALID_EMAIL = "invalid-email";

	private static final String INVALID_CREDENTIALS = "invalid-credentials";

	private static final String SESSION_ENDED = "session-ended";

	private static final String USER_LOCKED = "user-locked";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String NOT_LOCAL_USER = "not-local-user";

	private static final String EMAIL_TAKEN = "email-taken";

	private static final String TOTP_CHALLENGE_ENDED = "totp-challenge-ended";

	/** The longest password that core reads from a body; a longer one makes the body not valid. */
	private static final int MAX_LENGTH = 256;

	/** A time step of the TOTP codes. */
	private static final long TIME_STEP_SECONDS = 30;

	/** U+1F600, a character outside the Basic Multilingual Plane: 1 code point in 2 {@code char} values, 4 bytes. */
	private static final String EMOJI = "\uD83D\uDE00";

	/** U+00E4, a letter with 2 bytes in UTF-8. */
	private static final String TWO_BYTE_LETTER = "\u00E4";

	private static final String ISSUER = "https://idp.example.com/realms/oc";

	private static final String LDAP_DIRECTORY = "directory-1";

	private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OwnAccountIntegrationTest.class, () -> dataDir);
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
	StepBeforeTheBody lateBody;

	@Autowired
	TokenSignature signature;

	@AfterEach
	void removeTheStep() {
		lateBody.clear();
	}

	@BeforeEach
	void keepOnlyTheDefaultAdmin() {
		mongo.remove(new Query(where(STORED_USERNAME).ne(DEFAULT_ADMIN)), UserDocument.class);
	}

	// The change of the own password.

	@Test
	void changePasswordGivesStatus204WithoutABodyWhenTheCurrentPasswordIsCorrect() {
		Account user = storeAccount("ada", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(login), user.password(),
				newPassword());

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(change).bodyText().isEmpty();
	}

	@Test
	void changePasswordLetsTheUserLogInWithTheNewPasswordAndNotWithTheOldOneWhenTheChangeSucceeds() {
		Account user = storeAccount("abe", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String newPassword = newPassword();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(login), user.password(), newPassword);

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult loginWithTheNewPassword = LoginRequests.logIn(mvc, user.username(), newPassword);
		assertThat(loginWithTheNewPassword).as("the login with the new password").hasStatusOk();
		assertThat(LoginRequests.me(mvc, sessionJwtOf(loginWithTheNewPassword)))
			.as("the current user of the new session")
			.bodyJson()
			.extractingPath("$." + ID)
			.isEqualTo(user.id());
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), user.password()),
				HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
	}

	/** The steps of the hand test of the change of the password. */
	@Test
	void changePasswordEndsTheOtherSessionAndKeepsTheSessionOfTheRequestWhenACorrectCurrentPasswordFollowsAWrongOne() {
		Account user = storeAccount("bea", Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		MvcTestResult other = logInWithTokens(user);
		String newPassword = newPassword();
		LoginRequests.assertProblem(
				UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), newPassword(), newPassword),
				HttpStatus.BAD_REQUEST, INVALID_CREDENTIALS);

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), user.password(), newPassword);

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertSessionEnded(other);
		assertSessionOpen(own);
	}

	@Test
	void changePasswordEndsEachOtherSessionAndKeepsTheSessionOfTheRequestWhenTheUserHasThreeSessions() {
		Account user = storeAccount("bob", Roles.MEMBER);
		MvcTestResult first = logInWithTokens(user);
		MvcTestResult own = logInWithTokens(user);
		MvcTestResult third = logInWithTokens(user);

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), user.password(),
				newPassword());

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertSessionEnded(first);
		assertSessionEnded(third);
		assertSessionOpen(own);
	}

	/**
	 * The TOTP code of the case is the code of the time step after the one of the confirmation: core did not accept it
	 * yet, and it is in the window of core also when the test crosses the end of a time step. The TOTP login of the new
	 * password accepts it, so the refused TOTP login of the old password fails only because its TOTP challenge ended.
	 */
	@Test
	void changePasswordEndsEachTotpLoginThatTheOldPasswordStartedWhenTheUserHasTotpOn() {
		Account user = storeAccount("cid", Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		String totpSecret = LoginRequests.turnOnTotpAndKeepTheSecret(mvc, sessionJwtOf(own), Instant.now());
		String totpCode = TotpFixture.code(totpSecret, Instant.now().plusSeconds(TIME_STEP_SECONDS));
		String challengeOfTheOldPassword = totpChallengeOfALogin(user, user.password());
		String newPassword = newPassword();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), user.password(), newPassword);

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, challengeOfTheOldPassword, totpCode),
				HttpStatus.UNAUTHORIZED, TOTP_CHALLENGE_ENDED);
		String challengeOfTheNewPassword = totpChallengeOfALogin(user, newPassword);
		assertThat(LoginRequests.totpLogin(mvc, challengeOfTheNewPassword, totpCode))
			.as("the TOTP login of the new password with the same TOTP code")
			.hasStatusOk();
	}

	@Test
	void changePasswordKeepsTheSessionAndThePasswordOfAnotherUserWhenItEndsTheOtherSessionsOfTheUser() {
		Account user = storeAccount("dag", Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		Account other = storeAccount("dan", Roles.MEMBER);
		MvcTestResult otherLogin = logInWithTokens(other);

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), user.password(),
				newPassword());

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertSessionOpen(otherLogin);
		assertThat(LoginRequests.logIn(mvc, other.username(), other.password()))
			.as("the login of the other user with its password")
			.hasStatusOk();
	}

	@Test
	void changePasswordChangesOnlyThePasswordHashWhenTheUserIsAnAdminWithAnEmailAndTotpOn() {
		Account user = storeAccount("eva", Roles.ADMIN, Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		LoginRequests.turnOnTotp(mvc, sessionJwtOf(own), Instant.now());
		UserDocument before = storedUser(user.id());
		assertThat(before.isTotpOn()).as("TOTP of the user before the change").isTrue();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), user.password(),
				newPassword());

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		UserDocument after = storedUser(user.id());
		assertThat(after).as("the stored user without its password hash")
			.usingRecursiveComparison()
			.ignoringFields(STORED_PASSWORD_HASH)
			.isEqualTo(before);
		assertThat(after.passwordHash()).as("the stored password hash").isNotEqualTo(before.passwordHash());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("newPasswordsThatBreakThePasswordRules")
	void changePasswordGivesStatus400InvalidPasswordAndChangesNothingWhenTheNewPasswordBreaksThePasswordRules(
			String kind, String newPassword) {
		Account user = storeAccount("fay", Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		MvcTestResult other = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), user.password(), newPassword);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_PASSWORD);
		assertPasswordKept(user, before, other);
	}

	/** The name of each kind, and a new password of that kind; no value is longer than 256 characters. */
	static Stream<Arguments> newPasswordsThatBreakThePasswordRules() {
		return Stream.of(arguments("11 characters", newPassword().substring(0, 11)),
				arguments("11 characters outside the Basic Multilingual Plane", EMOJI.repeat(11)),
				arguments("37 characters of 2 bytes, 74 bytes", TWO_BYTE_LETTER.repeat(37)),
				arguments("73 characters of 1 byte", "p".repeat(73)),
				arguments("256 characters", "p".repeat(MAX_LENGTH)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("newPasswordsAtALimitOfThePasswordRules")
	void changePasswordKeepsTheNewPasswordWhenItIsAtALimitOfThePasswordRules(String kind, String newPassword) {
		Account user = storeAccount("gil", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(login), user.password(), newPassword);

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(LoginRequests.logIn(mvc, user.username(), newPassword)).as("the login with the new password")
			.hasStatusOk();
	}

	/** The name of each kind, and a new password of that kind that follows the password rules. */
	static Stream<Arguments> newPasswordsAtALimitOfThePasswordRules() {
		return Stream.of(arguments("12 characters", newPassword().substring(0, 12)),
				arguments("12 characters outside the Basic Multilingual Plane, 48 bytes", EMOJI.repeat(12)),
				arguments("36 characters of 2 bytes, 72 bytes", TWO_BYTE_LETTER.repeat(36)),
				arguments("72 characters of 1 byte", "p".repeat(72)));
	}

	@Test
	void changePasswordGivesStatus400InvalidCredentialsAndChangesNothingWhenTheCurrentPasswordIsWrong() {
		Account user = storeAccount("hal", Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		MvcTestResult other = logInWithTokens(user);
		UserDocument before = storedUser(user.id());
		String newPassword = newPassword();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), newPassword(), newPassword);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CREDENTIALS);
		assertPasswordKept(user, before, other);
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), newPassword), HttpStatus.UNAUTHORIZED,
				INVALID_CREDENTIALS);
	}

	@Test
	void changePasswordGivesStatus400InvalidCredentialsAndChangesNothingWhenTheCurrentPasswordHas256Characters() {
		Account user = storeAccount("hob", Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		MvcTestResult other = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(own), "p".repeat(MAX_LENGTH),
				newPassword());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CREDENTIALS);
		assertPasswordKept(user, before, other);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("passwordBodiesThatAreNotValid")
	void changePasswordGivesStatus400BadRequestAndChangesNothingWhenTheBodyIsNotValid(String kind,
			Function<String, String> bodyWithTheCurrentPassword) {
		Account user = storeAccount("ivy", Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		MvcTestResult other = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnPasswordWithBody(mvc, sessionJwtOf(own),
				bodyWithTheCurrentPassword.apply(user.password()));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, BAD_REQUEST);
		assertPasswordKept(user, before, other);
	}

	/**
	 * The name of each kind, and the body of that kind for the correct current password, so that only the form of the
	 * body is wrong.
	 */
	static Stream<Arguments> passwordBodiesThatAreNotValid() {
		return Stream.of(arguments("a text that is not JSON", body(current -> "this is not JSON")),
				arguments("no current password", body(current -> UserRequests.jsonBody(Map.of(NEW_PASSWORD,
						newPassword())))),
				arguments("no new password", body(current -> UserRequests.jsonBody(Map.of(CURRENT_PASSWORD, current)))),
				arguments("a current password longer than 256 characters",
						body(current -> UserRequests.ownPasswordBody("p".repeat(MAX_LENGTH + 1), newPassword()))),
				arguments("a new password longer than 256 characters",
						body(current -> UserRequests.ownPasswordBody(current, "p".repeat(MAX_LENGTH + 1)))));
	}

	@Test
	void changePasswordWritesNeitherTheCurrentNorTheNewPasswordToTheLogWhenTheChangeSucceeds(CapturedOutput output) {
		Account user = storeAccount("jay", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String newPassword = newPassword();
		int mark = output.getAll().length();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(login), user.password(), newPassword);

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(logSince(output, mark)).as("the log of the change").doesNotContain(user.password(), newPassword);
	}

	@Test
	void changePasswordWritesNeitherTheWrongCurrentNorTheNewPasswordToTheLogWhenTheCurrentPasswordIsWrong(
			CapturedOutput output) {
		Account user = storeAccount("joe", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String wrongPassword = newPassword();
		String newPassword = newPassword();
		int mark = output.getAll().length();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwtOf(login), wrongPassword, newPassword);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CREDENTIALS);
		assertThat(logSince(output, mark)).as("the log of the refused change")
			.doesNotContain(wrongPassword, newPassword);
	}

	// The change of the own email.

	@Test
	void changeEmailGivesStatus204WithoutABodyAndKeepsTheEmailInLowerCaseWhenTheCurrentPasswordIsCorrect() {
		Account user = storeAccount("kai", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String email = newEmail();

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), user.password(),
				email.toUpperCase(Locale.ROOT));

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(change).bodyText().isEmpty();
		assertThat(storedEmailText(user.username())).as("the email as the user document holds it").isEqualTo(email);
	}

	@Test
	void changeEmailLetsTheUserLogInWithTheNewEmailAndNotWithTheOldOneWhenTheChangeSucceeds() {
		Account user = storeAccount("kim", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String email = newEmail();

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), user.password(), email);

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult loginWithTheNewEmail = LoginRequests.logIn(mvc, email, user.password());
		assertThat(loginWithTheNewEmail).as("the login with the new email").hasStatusOk();
		assertThat(LoginRequests.me(mvc, sessionJwtOf(loginWithTheNewEmail)))
			.as("the current user of the new session")
			.bodyJson()
			.extractingPath("$." + ID)
			.isEqualTo(user.id());
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.email(), user.password()), HttpStatus.UNAUTHORIZED,
				INVALID_CREDENTIALS);
	}

	@Test
	void changeEmailKeepsEachSessionOfTheUserWhenTheChangeSucceeds() {
		Account user = storeAccount("lea", Roles.MEMBER);
		MvcTestResult own = logInWithTokens(user);
		MvcTestResult other = logInWithTokens(user);

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(own), user.password(), newEmail());

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertSessionOpen(own);
		assertSessionOpen(other);
	}

	@Test
	void changeEmailAcceptsTheOwnEmailInAnotherLetterCaseWhenTheUserHasThatEmail() {
		Account user = storeAccount("lou", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), user.password(),
				user.email().toUpperCase(Locale.ROOT));

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedEmailText(user.username())).as("the email as the user document holds it")
			.isEqualTo(user.email());
	}

	@Test
	void changeEmailKeepsTheEmailWhenTheUserHadNoEmail() {
		String username = newUsername("max");
		String password = newPassword();
		UserDocument stored = UserFixture.aUser(username, password)
			.withRoles(Roles.MEMBER)
			.storeIn(tenantRunner, documents);
		assertThat(stored.email()).as("the email of the user before the change").isNull();
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of the user without an email").hasStatusOk();
		String email = newEmail();

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), password, email);

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedEmailText(username)).as("the email as the user document holds it").isEqualTo(email);
	}

	@ParameterizedTest
	@ValueSource(strings = { "anna.example.com", "@example.com", "anna@", "anna@smith@example.com",
			"anna smith@example.com", "anna\u00A0smith@example.com", "anna\u0007smith@example.com" })
	void changeEmailGivesStatus400InvalidEmailAndChangesNothingWhenTheEmailHasNotTheFormOfAnEmail(String email) {
		Account user = storeAccount("mia", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), user.password(), email);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_EMAIL);
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
	}

	@Test
	void changeEmailGivesStatus400InvalidCredentialsAndChangesNothingWhenTheCurrentPasswordIsWrong() {
		Account user = storeAccount("ned", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());
		String email = newEmail();

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), newPassword(), email);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CREDENTIALS);
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
		assertThat(LoginRequests.logIn(mvc, user.email(), user.password())).as("the login with the old email")
			.hasStatusOk();
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, email, user.password()), HttpStatus.UNAUTHORIZED,
				INVALID_CREDENTIALS);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("emailBodiesThatAreNotValid")
	void changeEmailGivesStatus400BadRequestAndChangesNothingWhenTheBodyIsNotValid(String kind,
			Function<String, String> bodyWithTheCurrentPassword) {
		Account user = storeAccount("nia", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnEmailWithBody(mvc, sessionJwtOf(login),
				bodyWithTheCurrentPassword.apply(user.password()));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, BAD_REQUEST);
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
	}

	/**
	 * The name of each kind, and the body of that kind for the correct current password, so that only the form of the
	 * body is wrong.
	 */
	static Stream<Arguments> emailBodiesThatAreNotValid() {
		return Stream.of(arguments("a text that is not JSON", body(current -> "this is not JSON")),
				arguments("no current password", body(current -> UserRequests.jsonBody(Map.of(EMAIL, newEmail())))),
				arguments("no email", body(current -> UserRequests.jsonBody(Map.of(CURRENT_PASSWORD, current)))),
				arguments("an email that is null", body(current -> {
					Map<String, Object> fields = new LinkedHashMap<>();
					fields.put(CURRENT_PASSWORD, current);
					fields.put(EMAIL, null);
					return UserRequests.jsonBody(fields);
				})),
				arguments("a current password longer than 256 characters",
						body(current -> UserRequests.ownEmailBody("p".repeat(MAX_LENGTH + 1), newEmail()))));
	}

	@Test
	void changeEmailGivesStatus409EmailTakenAndChangesNothingWhenAnotherUserHasTheEmailInAnotherLetterCase() {
		Account owner = storeAccount("ora", Roles.MEMBER);
		UserDocument ownerBefore = storedUser(owner.id());
		Account user = storeAccount("pam", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), user.password(),
				owner.email().toUpperCase(Locale.ROOT));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
		assertThat(storedUser(owner.id())).as("the stored owner of the email").isEqualTo(ownerBefore);
	}

	@Test
	void changeEmailGivesStatus409EmailTakenAndChangesNothingWhenAnotherUserHasTheEmailAsItsUsername() {
		String takenEmail = newEmail();
		UserFixture.aUser(takenEmail, newPassword()).withRoles(Roles.MEMBER).storeIn(tenantRunner, documents);
		Account user = storeAccount("pat", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), user.password(), takenEmail);

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
	}

	@Test
	void changeEmailGivesStatus409EmailTakenAndChangesNothingWhenAnotherUserHasTheEmailAsItsUsernameWithUpperCase() {
		String usernameInUse = newEmail().toUpperCase(Locale.ROOT);
		UserFixture.aUser(usernameInUse, newPassword()).withRoles(Roles.MEMBER).storeIn(tenantRunner, documents);
		Account user = storeAccount("pia", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), user.password(), usernameInUse);

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
	}

	@Test
	void changeEmailGivesStatus400InvalidCredentialsAndNotEmailTakenWhenTheCurrentPasswordIsWrongAndTheEmailIsTaken() {
		Account owner = storeAccount("quy", Roles.MEMBER);
		Account user = storeAccount("ray", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		UserDocument before = storedUser(user.id());

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), newPassword(), owner.email());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CREDENTIALS);
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
	}

	@Test
	void changeEmailWritesNeitherTheEmailNorThePasswordToTheLogWhenTheChangeSucceeds(CapturedOutput output) {
		Account user = storeAccount("rae", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String email = newEmail();
		int mark = output.getAll().length();

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), user.password(), email);

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(logSince(output, mark)).as("the log of the change").doesNotContain(email, user.password());
	}

	@Test
	void changeEmailWritesNeitherTheEmailNorTheWrongPasswordToTheLogWhenTheCurrentPasswordIsWrong(
			CapturedOutput output) {
		Account user = storeAccount("sue", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String wrongPassword = newPassword();
		String email = newEmail();
		int mark = output.getAll().length();

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwtOf(login), wrongPassword, email);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CREDENTIALS);
		assertThat(logSince(output, mark)).as("the log of the refused change").doesNotContain(email, wrongPassword);
	}

	// Each change of the own account: the user without a role, and the refusals.

	/**
	 * A local user without a role passes no permission rule of a role, so the change succeeds only when its endpoint
	 * needs a session JWT and no role.
	 */
	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus204AndKeepsTheNewValueWhenTheLocalUserHasNoRole(OwnChange change) {
		Account user = storeAccount("abi");
		assertThat(storedUser(user.id()).roles()).as("the stored roles of the user").isEmpty();
		String sessionJwt = sessionJwtOf(logInWithTokens(user));
		assertThat(LoginRequests.me(mvc, sessionJwt)).as("the roles of the session JWT")
			.bodyJson()
			.extractingPath("$." + UserRequests.ROLES)
			.asArray()
			.isEmpty();
		String newValue = change.newValue();

		MvcTestResult response = send(change, sessionJwt, change.bodyWith(user.password(), newValue));

		assertThat(response).hasStatus(HttpStatus.NO_CONTENT);
		switch (change) {
			case PASSWORD -> assertThat(LoginRequests.logIn(mvc, user.username(), newValue))
				.as("the login with the new password")
				.hasStatusOk();
			case EMAIL -> assertThat(storedEmailText(user.username())).as("the email as the user document holds it")
				.isEqualTo(newValue);
		}
	}

	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus401WithoutABodyAndMakesNoUserWhenTheUserWasDeletedAfterItsLogin(OwnChange change) {
		Account user = storeAccount("tom", Roles.MEMBER);
		String sessionJwt = sessionJwtOf(logInWithTokens(user));
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(user.id())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult response = send(change, sessionJwt, change.bodyWith(user.password()));

		assertThat(response).hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document of the deleted user").isNull();
	}

	/**
	 * The same body with the session JWT is a valid change, so the refusal comes from the missing token alone, and not
	 * from the body or from a path without an endpoint.
	 */
	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus401WithoutABodyAndChangesNothingWhenTheRequestHasNoToken(OwnChange change) {
		Account user = storeAccount("uma", Roles.MEMBER);
		String sessionJwt = sessionJwtOf(logInWithTokens(user));
		UserDocument before = storedUser(user.id());
		String body = change.bodyWith(user.password());

		MvcTestResult response = mvc.put().uri(change.path).contentType(MediaType.APPLICATION_JSON).content(body)
			.exchange();

		assertThat(response).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(response).bodyText().isEmpty();
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
		assertThat(send(change, sessionJwt, body)).as("the same change with the session JWT")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus403AccessDeniedAndChangesNothingWhenTheUserIsLockedAfterItsLogin(OwnChange change) {
		Account user = storeAccount("val", Roles.MEMBER);
		String sessionJwt = sessionJwtOf(logInWithTokens(user));
		lock(user.id());
		UserDocument before = storedUser(user.id());

		MvcTestResult response = send(change, sessionJwt, change.bodyWith(user.password()));

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
	}

	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus403UserLockedAndChangesNothingWhenTheUserIsLockedWhileTheBodyArrives(OwnChange change) {
		Account user = storeAccount("vera", Roles.MEMBER);
		String sessionJwt = sessionJwtOf(logInWithTokens(user));
		UserDocument before = storedUser(user.id());
		lateBody.set(() -> lock(user.id()));

		MvcTestResult response = send(change, sessionJwt, change.bodyWith(user.password()));

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, USER_LOCKED);
		assertThat(storedUser(user.id()).passwordHash()).as("the password hash").isEqualTo(before.passwordHash());
		assertThat(storedUser(user.id()).email()).as("the email").isEqualTo(before.email());
	}

	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus401SessionEndedAndMakesNoUserWhenTheUserIsDeletedWhileTheBodyArrives(OwnChange change) {
		Account user = storeAccount("theo", Roles.MEMBER);
		String sessionJwt = sessionJwtOf(logInWithTokens(user));
		lateBody.set(() -> mongo.remove(new Query(where("_id").is(user.id())), UserDocument.class));

		MvcTestResult response = send(change, sessionJwt, change.bodyWith(user.password()));

		LoginRequests.assertProblem(response, HttpStatus.UNAUTHORIZED, SESSION_ENDED);
		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document of the deleted user").isNull();
	}

	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus409NotLocalUserAndChangesNothingWhenTheUserHasAnLdapLinkAndAPasswordHash(OwnChange change) {
		String password = newPassword();
		UserDocument ldapUser = storeLdapUserWithPasswordHash("wes", PASSWORD_ENCODER.encode(password));
		UserDocument before = storedUser(ldapUser.id());
		assertThat(before.passwordHash()).as("the stored password hash before the change").isNotNull();

		MvcTestResult response = send(change, fixtureSessionJwtOf(ldapUser), change.bodyWith(password));

		LoginRequests.assertProblem(response, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(storedUser(ldapUser.id())).as("the stored user").isEqualTo(before);
	}

	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus409NotLocalUserAndChangesNothingWhenTheUserHasAnLdapLink(OwnChange change) {
		UserDocument ldapUser = storeLdapUserWithPasswordHash("xan", null);
		UserDocument before = storedUser(ldapUser.id());

		MvcTestResult response = send(change, fixtureSessionJwtOf(ldapUser), change.bodyWith(newPassword()));

		LoginRequests.assertProblem(response, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(storedUser(ldapUser.id())).as("the stored user").isEqualTo(before);
	}

	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus409NotLocalUserAndChangesNothingWhenTheUserHasAnOidcLinkAndNoPassword(OwnChange change) {
		String username = newUsername("yul");
		UserDocument oidcUser = UserFixture.aUserWithoutPassword(username)
			.withEmail(newEmail())
			.withRoles(Roles.MEMBER)
			.withOidcLink(ISSUER, "subject-of-" + username)
			.storeIn(tenantRunner, documents);
		UserDocument before = storedUser(oidcUser.id());

		MvcTestResult response = send(change, fixtureSessionJwtOf(oidcUser), change.bodyWith(newPassword()));

		LoginRequests.assertProblem(response, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(storedUser(oidcUser.id())).as("the stored user").isEqualTo(before);
	}

	@ParameterizedTest
	@EnumSource(OwnChange.class)
	void changeGivesStatus409NotLocalUserAndKeepsThePasswordHashWhenTheUserHasAnOidcLinkAndAPassword(
			OwnChange change) {
		String username = newUsername("zed");
		String password = newPassword();
		UserDocument oidcUser = UserFixture.aUser(username, password)
			.withEmail(newEmail())
			.withRoles(Roles.MEMBER)
			.withOidcLink(ISSUER, "subject-of-" + username)
			.storeIn(tenantRunner, documents);
		UserDocument before = storedUser(oidcUser.id());

		MvcTestResult response = send(change, fixtureSessionJwtOf(oidcUser), change.bodyWith(password));

		LoginRequests.assertProblem(response, HttpStatus.CONFLICT, NOT_LOCAL_USER);
		assertThat(storedUser(oidcUser.id())).as("the stored user, with its password hash").isEqualTo(before);
	}

	/**
	 * The 2 changes of the own account, each with the path of its endpoint and a body with a valid new value that no
	 * other case uses.
	 */
	enum OwnChange {

		PASSWORD(UserRequests.OWN_PASSWORD_PATH) {
			@Override
			String newValue() {
				return newPassword();
			}

			@Override
			String bodyWith(String currentPassword, String newValue) {
				return UserRequests.ownPasswordBody(currentPassword, newValue);
			}
		},

		EMAIL(UserRequests.OWN_EMAIL_PATH) {
			@Override
			String newValue() {
				return newEmail();
			}

			@Override
			String bodyWith(String currentPassword, String newValue) {
				return UserRequests.ownEmailBody(currentPassword, newValue);
			}
		};

		private final String path;

		OwnChange(String path) {
			this.path = path;
		}

		/** A valid new value of the change that no other case uses: a new password, or a new email in lower case. */
		abstract String newValue();

		/** The body of the change with the current password and the new value. */
		abstract String bodyWith(String currentPassword, String newValue);

		/** The body of the change with the current password and a valid new value. */
		String bodyWith(String currentPassword) {
			return bodyWith(currentPassword, newValue());
		}

	}

	/** The change with the body, with the session JWT as the bearer token. */
	private MvcTestResult send(OwnChange change, String sessionJwt, String body) {
		return switch (change) {
			case PASSWORD -> UserRequests.changeOwnPasswordWithBody(mvc, sessionJwt, body);
			case EMAIL -> UserRequests.changeOwnEmailWithBody(mvc, sessionJwt, body);
		};
	}

	/** The body of a case as a function of the correct current password. */
	private static Function<String, String> body(Function<String, String> bodyWithTheCurrentPassword) {
		return bodyWithTheCurrentPassword;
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
	 * The user document of the OpenCelium user is the one before, the other session of the user stays, and the old
	 * password still logs in.
	 */
	private void assertPasswordKept(Account user, UserDocument before, MvcTestResult otherLogin) {
		assertThat(storedUser(user.id())).as("the stored user").isEqualTo(before);
		assertSessionOpen(otherLogin);
		assertThat(LoginRequests.logIn(mvc, user.username(), user.password())).as("the login with the old password")
			.hasStatusOk();
	}

	/** Locks the OpenCelium user after its login, as a lock of an admin leaves the user document. */
	private void lock(String userId) {
		UpdateResult result = mongo.updateFirst(new Query(where("_id").is(userId)),
				new Update().set(STORED_LOCKED, true), UserDocument.class);
		assertThat(result.getMatchedCount()).as("the changed user documents").isEqualTo(1);
	}

	/** The log after the mark. */
	private static String logSince(CapturedOutput output, int mark) {
		return output.getAll().substring(mark);
	}

	/** The stored user document of the OpenCelium user. */
	private UserDocument storedUser(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored user %s", userId).isNotNull();
		return stored;
	}

	/**
	 * The email in the user document of the OpenCelium user with the username, as the database holds it: the user
	 * document turns each email into lower case when it reads it, so only the plain document shows the stored form.
	 */
	private String storedEmailText(String username) {
		Document stored = mongo.getCollection(USERS).find(Filters.eq(STORED_USERNAME, username)).first();
		assertThat(stored).as("the user document of %s", username).isNotNull();
		return stored.getString(STORED_EMAIL);
	}

	/** The session JWT of the login. */
	private static String sessionJwtOf(MvcTestResult login) {
		return LoginRequests.sessionJwtOf(login);
	}

	/** A session JWT from the fixture for a stored OpenCelium user that no local login of a test logs in. */
	private String fixtureSessionJwtOf(UserDocument user) {
		return SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, user.id(), user.roles());
	}

	/** A successful local login of the OpenCelium user, with the session JWT and the refresh token of its session. */
	private MvcTestResult logInWithTokens(Account account) {
		MvcTestResult login = LoginRequests.logIn(mvc, account.username(), account.password());
		assertThat(login).as("the login of the user %s", account.id()).hasStatusOk();
		return login;
	}

	/** The TOTP challenge of a login of the OpenCelium user with TOTP on and the password. */
	private String totpChallengeOfALogin(Account user, String password) {
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), password);
		assertThat(login).as("the login of the user %s with the password", user.id()).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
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
	 * Stores an OpenCelium user of the self-host tenant with an LDAP link, as an LDAP login keeps it.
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

	/** A username that no other case uses, with the prefix. */
	private static String newUsername(String prefix) {
		return prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	/** An email in lower case that no other case uses. */
	private static String newEmail() {
		return newUsername("mail") + "@example.com";
	}

	/** A password of 40 characters of 1 byte that no other case uses: it follows the password rules. */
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
