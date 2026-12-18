package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.UserSessions;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The 2 resets of an admin when a step after the write of the user document fails.
 * <p>
 * When the end of the sessions fails during a password reset, the reset fails: the error leaves the endpoint before
 * the endpoint writes a response, so no response shows the generated password. The user document keeps the new
 * password, so the old password logs in no more. Core writes a warning that names the OpenCelium user by user ID and
 * holds no username, no email and not the old password. A second reset gives a new password and ends the sessions.
 * <p>
 * When the delete of 1 secret of the removed TOTP data fails during a TOTP reset, the reset still gives the status code
 * 204 and the TOTP data are gone: core deletes each other secret of the removed TOTP data, and writes a warning that
 * names the secret ID of the failed delete and the user ID, and no username and no email.
 * <p>
 * Spies of the end of the sessions and of the secret storage of the application make the step fail for 1 OpenCelium
 * user or for 1 secret of a case; each other call runs the real code. Each case starts with the default admin as the only
 * OpenCelium user, and stores and logs in its own OpenCelium users. The clock of the application is the real clock, so
 * the TOTP code of a confirmation is the code of the real time.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ResetFailureIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	/** The field of the user document with the username. */
	private static final String STORED_USERNAME = "username";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String INVALID_CREDENTIALS = "invalid-credentials";

	private static final String SESSION_ENDED = "session-ended";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ResetFailureIntegrationTest.class, () -> dataDir);
	}

	/** The end of the sessions of the application, which fails for the OpenCelium user of a case. */
	@MockitoSpyBean
	UserSessions userSessions;

	/** The secret storage of the application, which fails the delete of 1 secret of a case. */
	@MockitoSpyBean
	SecretProvider secrets;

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

	/**
	 * The error leaves the endpoint before it writes a response, so MockMvc gives no response at all and a servlet
	 * container answers with its error response: no response holds the generated password.
	 */
	@Test
	void resetPasswordFailsWithTheErrorAndGivesNoResponseWhenTheSessionsDoNotEnd() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("ann", Roles.MEMBER);
		willThrow(new IllegalStateException("The session records do not delete.")).given(userSessions)
			.endAll(user.id());

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).as("the reset whose sessions do not end").hasFailed();
		assertThat(causesOf(reset.getUnresolvedException())).as("the error of the reset and its causes")
			.hasAtLeastOneElementOfType(IllegalStateException.class);
	}

	@Test
	void resetPasswordKeepsTheNewPasswordAndWritesAWarningWithTheUserIdWhenTheSessionsDoNotEnd(
			CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("bob", Roles.MEMBER);
		UserDocument before = storedUser(user.id());
		willThrow(new IllegalStateException("The session records do not delete.")).given(userSessions)
			.endAll(user.id());
		int mark = output.getAll().length();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).as("the reset whose sessions do not end").hasFailed();
		assertThat(storedUser(user.id()).passwordHash()).as("the stored password hash")
			.isNotNull()
			.isNotEqualTo(before.passwordHash());
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), user.password()),
				HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
		assertThat(linesWith(output, mark, user.id())).as("the warnings with the user ID of the user")
			.filteredOn(line -> line.contains(" WARN "))
			.singleElement()
			.satisfies(line -> assertThat(line).doesNotContain(user.username(), user.email(), user.password()));
	}

	@Test
	void resetPasswordEndsTheSessionsAndGivesANewPasswordWhenTheAdminResetsAgainAfterTheSessionsDidNotEnd() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("cat", Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		willThrow(new IllegalStateException("The session records do not delete.")).willCallRealMethod()
			.given(userSessions)
			.endAll(user.id());
		assertThat(reset(admin, user.id())).as("the first reset, whose sessions do not end").hasFailed();

		MvcTestResult reset = reset(admin, user.id());

		assertThat(reset).hasStatusOk();
		LoginRequests.assertProblem(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(login)),
				HttpStatus.UNAUTHORIZED, SESSION_ENDED);
		assertThat(LoginRequests.logIn(mvc, user.username(), UserRequests.passwordOf(reset)))
			.as("the login with the generated password of the second reset")
			.hasStatusOk();
	}

	@Test
	void resetTotpGivesStatus204AndDeletesTheOtherSecretsWhenTheDeleteOfOneSecretFails() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("dan", Roles.MEMBER);
		UserDocument.Totp totp = turnOnTotp(user);
		SecretReference failing = totp.secret();
		List<String> otherSecretIds = totp.recoveryCodes().stream().map(SecretReference::id).toList();
		assertThat(otherSecretIds).as("the secrets of the recovery codes").isNotEmpty();
		failTheDeleteOf(failing);

		MvcTestResult reset = UserRequests.resetTotp(mvc, admin.sessionJwt(), user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(user.id()).totp()).as("the TOTP data of the user document").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant after the reset")
			.doesNotContainAnyElementsOf(otherSecretIds);
	}

	@Test
	void resetTotpWritesAWarningWithTheSecretIdAndTheUserIdWhenTheDeleteOfOneSecretFails(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("eve", Roles.MEMBER);
		UserDocument.Totp totp = turnOnTotp(user);
		SecretReference failing = totp.recoveryCodes().getFirst();
		failTheDeleteOf(failing);
		int mark = output.getAll().length();

		MvcTestResult reset = UserRequests.resetTotp(mvc, admin.sessionJwt(), user.id());

		assertThat(reset).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(linesWith(output, mark, failing.id())).as("the log lines with the secret ID of the failed delete")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(" WARN ", user.id())
				.doesNotContain(user.username(), user.email()));
	}

	/** A reset of the password of the OpenCelium user, with the session JWT of the sender. */
	private MvcTestResult reset(LoggedInUser sender, String userId) {
		return UserRequests.resetPassword(mvc, sender.sessionJwt(), userId);
	}

	/** The secret storage refuses the delete of the secret; each other delete runs the real code. */
	private void failTheDeleteOf(SecretReference secret) {
		willThrow(new IllegalStateException("The secret storage refuses the delete.")).given(secrets)
			.delete(argThat(reference -> reference != null && secret.id().equals(reference.id())));
	}

	/**
	 * Turns on TOTP for the OpenCelium user with the TOTP code that the authenticator app shows at the real time.
	 *
	 * @return the stored TOTP data, with the secret references of the TOTP secret and of the recovery codes
	 */
	private UserDocument.Totp turnOnTotp(Account user) {
		LoginRequests.turnOnTotp(mvc, logIn(user).sessionJwt(), Instant.now());
		UserDocument.Totp totp = storedUser(user.id()).totp();
		assertThat(totp).as("the TOTP data of the user %s", user.id()).isNotNull();
		assertThat(totp.state()).as("the TOTP state of the user %s", user.id()).isEqualTo(TotpState.ON);
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the reset").contains(totp.secret().id());
		return totp;
	}

	/** The exception and each of its causes, the first one first. */
	private static List<Throwable> causesOf(Throwable exception) {
		List<Throwable> causes = new ArrayList<>();
		for (Throwable cause = exception; cause != null && !causes.contains(cause); cause = cause.getCause()) {
			causes.add(cause);
		}
		return causes;
	}

	/** The log lines after the mark that hold the text. */
	private static List<String> linesWith(CapturedOutput output, int mark, String text) {
		return output.getAll().substring(mark).lines().filter(line -> line.contains(text)).toList();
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
		String email = newUsername("mail") + "@example.com";
		String password = "Pw-" + UUID.randomUUID();
		UserDocument user = UserFixture.aUser(username, password)
			.withEmail(email)
			.withRoles(roles)
			.storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password, email);
	}

	/** A username that no other case uses, with the prefix. */
	private static String newUsername(String prefix) {
		return prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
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
