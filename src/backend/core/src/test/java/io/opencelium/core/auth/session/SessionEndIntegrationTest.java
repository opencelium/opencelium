package io.opencelium.core.auth.session;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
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
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.UserSessions;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.LOCKED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The end of each session of 1 OpenCelium user. The contract of the user feature deletes each session record of the
 * OpenCelium user in the current tenant, so that a refresh token of such a session gets {@code session-ended}, also
 * after an unlock of the OpenCelium user. The sessions of each other OpenCelium user, and a session record of another
 * tenant, stay.
 * <p>
 * A lock by an admin ends each session of the locked OpenCelium user, also the session of an admin who locks itself
 * while another unlocked admin remains. Without the end of the sessions a refresh of a locked OpenCelium user still
 * fails; thus a case that must show the end of a session unlocks the OpenCelium user before the refresh, or reads the
 * session records.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, and stores and logs in its own OpenCelium users.
 * A session record of another tenant is written with the plain template: in the self-host mode the tenant runner runs
 * no other tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SessionEndIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String OTHER_TENANT = "tenant-a";

	/** The field of the user document with the username. */
	private static final String STORED_USERNAME = "username";

	/** The field of the session record with the user ID of the OpenCelium user of the session. */
	private static final String SESSION_USER_ID = "userId";

	private static final String SESSION_ENDED = "session-ended";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SessionEndIntegrationTest.class, () -> dataDir);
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
	UserSessions userSessions;

	@BeforeEach
	void keepOnlyTheDefaultAdmin() {
		mongo.remove(new Query(where(STORED_USERNAME).ne(DEFAULT_ADMIN)), UserDocument.class);
	}

	@Test
	void endAllEndsEachSessionOfTheUserWhenTheUserHasTwoSessions() {
		Account user = storeAccount("ann", Roles.MEMBER);
		MvcTestResult first = logIn(user);
		MvcTestResult second = logIn(user);

		endAll(user);

		assertSessionEnded(first);
		assertSessionEnded(second);
		assertThat(sessionRecordsOf(user)).as("the session records of the user").isZero();
	}

	@Test
	void endAllKeepsTheSessionsOfTheOtherUsersWhenItEndsTheSessionsOfAUser() {
		Account user = storeAccount("bob", Roles.MEMBER);
		Account other = storeAccount("cat", Roles.MEMBER);
		logIn(user);
		MvcTestResult otherLogin = logIn(other);

		endAll(user);

		assertThat(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(otherLogin)))
			.as("the refresh of the session of the other user")
			.hasStatusOk();
	}

	@Test
	void endAllKeepsTheSessionRecordOfAnotherTenantWhenItHasTheUserIdOfTheUser() {
		Account user = storeAccount("dan", Roles.MEMBER);
		Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		SessionRecord otherTenantSession = mongo.insert(new SessionRecord(UUID.randomUUID().toString(), OTHER_TENANT,
				user.id(), UUID.randomUUID().toString(), null, now, now.plus(Duration.ofHours(1))));

		endAll(user);

		assertThat(mongo.findById(otherTenantSession.id(), SessionRecord.class))
			.as("the session record of the other tenant")
			.isNotNull();
	}

	@Test
	void changeEndsEachSessionOfTheUserWhenAnAdminLocksIt() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		Account user = storeAccount("eve", Roles.MEMBER);
		MvcTestResult first = logIn(user);
		MvcTestResult second = logIn(user);

		MvcTestResult lock = UserRequests.change(mvc, admin, user.id(), lockedBody(true));

		assertThat(lock).as("the lock of the user").hasStatusOk();
		assertThat(sessionRecordsOf(user)).as("the session records of the user").isZero();
		assertSessionEnded(first);
		assertSessionEnded(second);
	}

	@Test
	void changeKeepsTheSessionsOfTheOtherUsersWhenAnAdminLocksAUser() {
		MvcTestResult adminLogin = LoginRequests.logInAsTheDefaultAdmin(mvc);
		Account user = storeAccount("fay", Roles.MEMBER);
		Account other = storeAccount("gus", Roles.MEMBER);
		logIn(user);
		MvcTestResult otherLogin = logIn(other);

		MvcTestResult lock = UserRequests.change(mvc, LoginRequests.sessionJwtOf(adminLogin), user.id(),
				lockedBody(true));

		assertThat(lock).as("the lock of the user").hasStatusOk();
		assertThat(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(otherLogin)))
			.as("the refresh of the session of the other user")
			.hasStatusOk();
		assertThat(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(adminLogin)))
			.as("the refresh of the session of the admin")
			.hasStatusOk();
	}

	@Test
	void changeEndsTheSessionsForGoodWhenAnAdminLocksAndThenUnlocksTheUser() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		Account user = storeAccount("hal", Roles.MEMBER);
		MvcTestResult login = logIn(user);

		MvcTestResult lock = UserRequests.change(mvc, admin, user.id(), lockedBody(true));
		MvcTestResult unlock = UserRequests.change(mvc, admin, user.id(), lockedBody(false));

		assertThat(lock).as("the lock of the user").hasStatusOk();
		assertThat(unlock).as("the unlock of the user").hasStatusOk();
		assertSessionEnded(login);
	}

	@Test
	void changeEndsTheSessionOfTheAdminWhenTheAdminLocksItselfAndAnotherUnlockedAdminRemains() {
		Account admin = storeAccount("ida", Roles.ADMIN);
		MvcTestResult login = logIn(admin);

		MvcTestResult lock = UserRequests.change(mvc, LoginRequests.sessionJwtOf(login), admin.id(), lockedBody(true));

		assertThat(lock).as("the lock of the admin by itself").hasStatusOk();
		assertThat(sessionRecordsOf(admin)).as("the session records of the admin").isZero();
		assertSessionEnded(login);
	}

	/** Ends each session of the OpenCelium user through the contract, in the self-host tenant. */
	private void endAll(Account user) {
		tenantRunner.run(TenantId.SELF_HOST, () -> userSessions.endAll(user.id()));
	}

	/** The refresh token of the login gets {@code session-ended}. */
	private void assertSessionEnded(MvcTestResult login) {
		LoginRequests.assertProblem(LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(login)),
				HttpStatus.UNAUTHORIZED, SESSION_ENDED);
	}

	private long sessionRecordsOf(Account user) {
		return mongo.count(new Query(where(SESSION_USER_ID).is(user.id())), SessionRecord.class);
	}

	/** The JSON body of a change of the lock state only. */
	private static String lockedBody(boolean locked) {
		return "{\"" + LOCKED + "\": " + locked + "}";
	}

	/**
	 * Stores a local OpenCelium user of the self-host tenant that is not locked, with the roles, and with a username and
	 * a password that no other case uses.
	 */
	private Account storeAccount(String prefix, String... roles) {
		String username = prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
		String password = "Pw-" + UUID.randomUUID();
		UserDocument user = UserFixture.aUser(username, password).withRoles(roles).storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password);
	}

	/** A successful local login of the OpenCelium user: a new session with its 2 tokens. */
	private MvcTestResult logIn(Account account) {
		MvcTestResult login = LoginRequests.logIn(mvc, account.username(), account.password());
		assertThat(login).as("the login of the user %s", account.id()).hasStatusOk();
		return login;
	}

	/**
	 * A stored local OpenCelium user and its password.
	 *
	 * @param id the user ID
	 */
	private record Account(String id, String username, String password) {

		@Override
		public String toString() {
			return "Account[id=" + id + "]";
		}

	}

}
