package io.opencelium.core.auth.account;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.UserSessions;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willThrow;

/**
 * The change of the own password when the end of the other sessions fails after the write of the new password hash.
 * <p>
 * The change fails: the error leaves the endpoint, and no response says that the change worked. The user document
 * keeps the new password, so the old password logs in no more and the new one logs in. Core writes a warning that
 * names the OpenCelium user by user ID and holds no username, no email, not the old password and not the new one. A
 * second change of the own password ends the other sessions and keeps the session of the request.
 * <p>
 * A spy of the end of the sessions of the application makes it fail for the OpenCelium user of a case; each other call
 * runs the real code. Each case stores and logs in its own local OpenCelium user.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class OwnAccountSessionFailureIntegrationTest {

	private static final String INVALID_CREDENTIALS = "invalid-credentials";

	private static final String SESSION_ENDED = "session-ended";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OwnAccountSessionFailureIntegrationTest.class, () -> dataDir);
	}

	/** The end of the sessions of the application, which fails for the OpenCelium user of a case. */
	@MockitoSpyBean
	UserSessions userSessions;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void changePasswordFailsWithTheErrorAndKeepsTheNewPasswordWhenTheOtherSessionsDoNotEnd() {
		Account user = storeAccount("ann");
		String sessionJwt = LoginRequests.sessionJwtOf(logInWithTokens(user.username(), user.password()));
		UserDocument before = storedUser(user.id());
		failTheEndOfTheOtherSessionsOf(user);
		String newPassword = newPassword();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwt, user.password(), newPassword);

		assertThat(change).as("the change whose other sessions do not end").hasFailed();
		assertThat(causesOf(change.getUnresolvedException())).as("the error of the change and its causes")
			.hasAtLeastOneElementOfType(IllegalStateException.class);
		assertThat(storedUser(user.id()).passwordHash()).as("the stored password hash")
			.isNotNull()
			.isNotEqualTo(before.passwordHash());
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), user.password()),
				HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
		assertThat(LoginRequests.logIn(mvc, user.username(), newPassword)).as("the login with the new password")
			.hasStatusOk();
	}

	@Test
	void changePasswordWritesAWarningWithTheUserIdAndNoValueWhenTheOtherSessionsDoNotEnd(CapturedOutput output) {
		Account user = storeAccount("bob");
		String sessionJwt = LoginRequests.sessionJwtOf(logInWithTokens(user.username(), user.password()));
		failTheEndOfTheOtherSessionsOf(user);
		String newPassword = newPassword();
		int mark = output.getAll().length();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwt, user.password(), newPassword);

		assertThat(change).as("the change whose other sessions do not end").hasFailed();
		assertThat(linesWith(output, mark, user.id())).as("the warnings with the user ID of the user")
			.filteredOn(line -> line.contains(" WARN "))
			.singleElement()
			.satisfies(line -> assertThat(line).doesNotContain(user.username(), user.email(), user.password(),
					newPassword));
	}

	@Test
	void changePasswordEndsTheOtherSessionsWhenTheUserChangesAgainAfterTheSessionsDidNotEnd() {
		Account user = storeAccount("cat");
		MvcTestResult own = logInWithTokens(user.username(), user.password());
		MvcTestResult other = logInWithTokens(user.username(), user.password());
		String sessionJwt = LoginRequests.sessionJwtOf(own);
		willThrow(new IllegalStateException("The session records do not delete.")).willCallRealMethod()
			.given(userSessions)
			.endAllExcept(eq(user.id()), anyString());
		String newPassword = newPassword();
		assertThat(UserRequests.changeOwnPassword(mvc, sessionJwt, user.password(), newPassword))
			.as("the first change, whose other sessions do not end")
			.hasFailed();

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwt, newPassword, newPassword());

		assertThat(change).hasStatus(HttpStatus.NO_CONTENT);
		LoginRequests.assertProblem(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(other)),
				HttpStatus.UNAUTHORIZED, SESSION_ENDED);
		assertThat(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(own)))
			.as("the refresh of the session of the request")
			.hasStatusOk();
	}

	/** The end of the other sessions of the OpenCelium user fails; each other call runs the real code. */
	private void failTheEndOfTheOtherSessionsOf(Account user) {
		willThrow(new IllegalStateException("The session records do not delete.")).given(userSessions)
			.endAllExcept(eq(user.id()), anyString());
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

	/** The stored user document of the OpenCelium user. */
	private UserDocument storedUser(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored user %s", userId).isNotNull();
		return stored;
	}

	/** A successful local login, with the session JWT and the refresh token of its session. */
	private MvcTestResult logInWithTokens(String username, String password) {
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of the user %s", username).hasStatusOk();
		return login;
	}

	/**
	 * Stores a local OpenCelium user of the self-host tenant with the role {@code MEMBER} that is not locked, and with a
	 * username, an email and a password that no other case uses.
	 */
	private Account storeAccount(String prefix) {
		String username = prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
		String email = username + "@example.com";
		String password = "Pw-" + UUID.randomUUID();
		UserDocument user = UserFixture.aUser(username, password)
			.withEmail(email)
			.withRoles(Roles.MEMBER)
			.storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password, email);
	}

	/** A password that follows the password rules and that no other case uses. */
	private static String newPassword() {
		return "New-" + UUID.randomUUID();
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
