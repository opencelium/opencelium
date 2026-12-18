package io.opencelium.core.auth.totp;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * A TOTP login and a request that turns off TOTP for the same OpenCelium user run at the same time. The request that
 * turns off TOTP deletes the TOTP secret after the TOTP login read the user and before it compares the TOTP code with
 * that secret. The TOTP login then gets the problem {@code totp-challenge-ended} with the status code 401 and starts no
 * session, as the TOTP login of a user that turned TOTP off after the password does, also when the read of the deleted
 * TOTP secret fails. TOTP stays off, and the tenant keeps no secret of the user.
 * <p>
 * The secret provider of the context runs 1 action before the next read of the TOTP secret of the user: the request
 * that turns off TOTP, with a recovery code, so that it does not read the TOTP secret itself. It runs in another thread
 * and ends before the read of the TOTP login goes on, so the order of the 2 requests is fixed.
 * <p>
 * The clock of the application is the test clock. The start is near the real time, because MongoDB removes a challenge
 * record after its end by the real time.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpLoginDisableRaceTest {

	private static final String USERS = "users";

	private static final String SESSIONS = "sessions";

	private static final String TOTP_CHALLENGES = "totp_challenges";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String SETTINGS = "settings";

	private static final String PASSWORD = "Race-Password-1";

	private static final Duration TIME_STEP = Duration.ofSeconds(30);

	/** The longest wait for the request that turns off TOTP. */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	/** 10 seconds into a time step of 30 seconds, near the real time. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.MINUTES).plusSeconds(10);

	private static final MutableClock CLOCK = new MutableClock(START);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpLoginDisableRaceTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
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
	ActionBeforeReadSecretProvider secrets;

	/**
	 * Each case starts at the same time, with the default admin as the only OpenCelium user, with the default of each
	 * setting, without a secret of the tenant, a session or a challenge record, and without an action before a read.
	 */
	@BeforeEach
	void resetTheClockTheUsersTheSettingsTheSessionsAndTheChallengeRecords() {
		CLOCK.set(START);
		secrets.clear();
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), USERS);
		mongo.getCollection(SETTINGS).deleteMany(new Document());
		mongo.getCollection(TENANT_SECRETS).deleteMany(new Document());
		mongo.getCollection(SESSIONS).deleteMany(new Document());
		mongo.getCollection(TOTP_CHALLENGES).deleteMany(new Document());
	}

	@Test
	void totpLoginGivesTotpChallengeEndedAndStartsNoSessionWhenADisableDeletesTheTotpSecretBeforeTheComparison()
			throws Exception {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);
		var disable = new CompletableFuture<MvcTestResult>();

		MvcTestResult totpLogin;
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			secrets.beforeTheNextRead(judy.totpSecretReference(), () -> disableAndWait(threads, judy, disable));
			totpLogin = LoginRequests.totpLogin(mvc, totpChallenge,
					TotpFixture.code(judy.totpSecret(), CLOCK.instant()));
		}
		finally {
			secrets.clear();
		}

		assertThat(disable).as("the disable before the comparison of the TOTP login").isDone();
		assertThat(disable.get()).as("the disable before the comparison of the TOTP login")
			.hasStatus(HttpStatus.NO_CONTENT);
		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
		UserDocument stored = mongo.findOne(query(where("username").is(judy.username())), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		assertThat(stored.totp()).as("the TOTP data of the user document").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	/**
	 * Turns off TOTP for the user with its password and an unused recovery code, in another thread, and waits until
	 * that request ended. The result goes to the future: a failure of the wait must not become the failure of the read.
	 */
	private void disableAndWait(ExecutorService threads, TotpUser user, CompletableFuture<MvcTestResult> result) {
		Future<MvcTestResult> running = threads.submit(() -> LoginRequests.totpDisable(mvc, user.sessionJwt(),
				PASSWORD, user.recoveryCodes().getFirst()));
		try {
			result.complete(running.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			result.completeExceptionally(ex);
		}
		catch (ExecutionException | TimeoutException ex) {
			result.completeExceptionally(ex);
		}
	}

	/**
	 * Stores a local OpenCelium user and turns on TOTP for it with the TOTP code of the time step of the clock. Then the
	 * clock goes 1 time step forward, so that the TOTP code of the time step of the clock is a code that core did not
	 * accept yet for the user. The session of the login before TOTP stays open.
	 */
	private TotpUser aUserWithTotpOn(String username) {
		UserFixture.aUser(username, PASSWORD).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, PASSWORD);
		assertThat(login).as("the login of %s before TOTP is on", username).hasStatusOk();
		String sessionJwt = LoginRequests.sessionJwtOf(login);
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc, sessionJwt,
				CLOCK.instant());
		CLOCK.advance(TIME_STEP);
		UserDocument stored = mongo.findOne(query(where("username").is(username)), UserDocument.class);
		assertThat(stored).as("the stored user %s", username).isNotNull();
		assertThat(stored.totp()).as("the TOTP data of the user %s", username).isNotNull();
		return new TotpUser(stored.id(), username, totpData.totpSecret(), stored.totp().secret(),
				totpData.recoveryCodes(), sessionJwt);
	}

	/** The TOTP challenge of a login of the user with the correct password. */
	private String totpChallengeOfALogin(TotpUser user) {
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), PASSWORD);
		assertThat(login).as("the login of %s with the password", user.username()).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
	}

	private long sessionsOf(TotpUser user) {
		return mongo.getCollection(SESSIONS).countDocuments(new Document("userId", user.id()));
	}

	private List<String> tenantSecretIds() {
		return mongo.getCollection(TENANT_SECRETS).find().map(secret -> String.valueOf(secret.get("_id")))
			.into(new ArrayList<>());
	}

	/**
	 * A stored local OpenCelium user with TOTP on, and the session JWT of its open session.
	 *
	 * @param totpSecret          the Base32 text of the TOTP secret, from which the test calculates the TOTP codes
	 * @param totpSecretReference the secret reference of the TOTP secret in the user document
	 * @param recoveryCodes       the 10 recovery codes of the confirm response
	 */
	private record TotpUser(String id, String username, String totpSecret, SecretReference totpSecretReference,
			List<String> recoveryCodes, String sessionJwt) {

	}

	/**
	 * The secret provider of the application with 1 action before the next read of 1 secret. The action runs in the
	 * thread of the read and ends before the read goes to the provider of the application. Each other read, each store
	 * and each delete go to the provider of the application at once.
	 */
	static final class ActionBeforeReadSecretProvider implements SecretProvider {

		private final SecretProvider delegate;

		private final AtomicReference<PendingAction> next = new AtomicReference<>();

		ActionBeforeReadSecretProvider(SecretProvider delegate) {
			this.delegate = Objects.requireNonNull(delegate, "delegate");
		}

		/** Runs the action 1 time, before the next read of the secret. */
		void beforeTheNextRead(SecretReference secret, Runnable action) {
			next.set(new PendingAction(Objects.requireNonNull(secret, "secret"),
					Objects.requireNonNull(action, "action")));
		}

		/** Removes an action that did not run. */
		void clear() {
			next.set(null);
		}

		@Override
		public SecretReference store(TenantId owner, byte[] plaintext) {
			return delegate.store(owner, plaintext);
		}

		@Override
		public byte[] read(SecretReference reference) {
			PendingAction pending = next.get();
			if (pending != null && pending.secret().equals(reference) && next.compareAndSet(pending, null)) {
				pending.action().run();
			}
			return delegate.read(reference);
		}

		@Override
		public void delete(SecretReference reference) {
			delegate.delete(reference);
		}

		private record PendingAction(SecretReference secret, Runnable action) {

		}

	}

	/** Puts the provider with the action around the secret provider of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class ActionOnTheSecretProvider {

		@Bean
		static BeanPostProcessor actionBeforeReadSecretProvider() {
			return new BeanPostProcessor() {

				@Override
				public Object postProcessAfterInitialization(Object bean, String beanName) {
					return bean instanceof SecretProvider provider && !(bean instanceof ActionBeforeReadSecretProvider)
							? new ActionBeforeReadSecretProvider(provider) : bean;
				}

			};
		}

	}

}
