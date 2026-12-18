package io.opencelium.core.auth.totp;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.fake.GatedSecretProvider;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * At the limit of the TOTP block, core refuses each code of the OpenCelium user, so core compares at most the limit of
 * codes with the TOTP secret of the user before the block, also when more wrong TOTP codes than the limit come with 1
 * TOTP challenge at the same time. No code of these gets a session; each gets {@code invalid-totp-code} or
 * {@code totp-blocked}, and a correct TOTP code after them gets {@code totp-blocked}.
 * <p>
 * The secret provider of the context has a gate on the reads of the TOTP secret of the user: each request that reads
 * it waits there until each other request of the group read it too or ended without a read. Thus no request counts a
 * wrong code before each other request passed the steps before the comparison, and the number of reads is the number
 * of compared codes. Core reads the TOTP secret only for a code of 6 digits, 1 time for each comparison.
 * <p>
 * The clock of the application is the test clock. The start is near the real time, because MongoDB removes a challenge
 * record after its end by the real time.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpLoginRaceTest {

	private static final String USERS = "users";

	private static final String SESSIONS = "sessions";

	private static final String TOTP_CHALLENGES = "totp_challenges";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String SETTINGS = "settings";

	private static final String PASSWORD = "Race-Password-1";

	/** The default of the setting {@code totp.max-wrong-codes}. */
	private static final int DEFAULT_LIMIT = 5;

	/** 3 times the limit: 10 more codes than the block lets core compare. */
	private static final int PARALLEL_CODES = 3 * DEFAULT_LIMIT;

	private static final Duration TIME_STEP = Duration.ofSeconds(30);

	/** The longest wait of a read at the gate, and of a request at the barrier. */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	/** 10 seconds into a time step of 30 seconds, near the real time. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.MINUTES).plusSeconds(10);

	private static final MutableClock CLOCK = new MutableClock(START);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpLoginRaceTest.class, () -> dataDir);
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
	GatedSecretProvider secrets;

	/**
	 * Each case starts at the same time, with the default admin as the only OpenCelium user, with the default of each
	 * setting, and without a secret of the tenant, a session or a challenge record.
	 */
	@BeforeEach
	void resetTheClockTheUsersTheSettingsTheSessionsAndTheChallengeRecords() {
		CLOCK.set(START);
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), USERS);
		mongo.getCollection(SETTINGS).deleteMany(new Document());
		mongo.getCollection(TENANT_SECRETS).deleteMany(new Document());
		mongo.getCollection(SESSIONS).deleteMany(new Document());
		mongo.getCollection(TOTP_CHALLENGES).deleteMany(new Document());
	}

	@Test
	void totpLoginComparesAtMostTheLimitOfCodesWhenThreeTimesTheLimitOfWrongTotpCodesComeAtTheSameTime()
			throws Exception {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		long sessionsBefore = sessionsOf(judy);

		List<MvcTestResult> results = new ArrayList<>();
		secrets.openGate(judy.totpSecretReference(), PARALLEL_CODES);
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			var together = new CyclicBarrier(PARALLEL_CODES);
			List<Future<MvcTestResult>> attempts = new ArrayList<>();
			for (int attempt = 1; attempt <= PARALLEL_CODES; attempt++) {
				attempts.add(threads.submit(attemptAtTheSameTime(together, totpChallenge, wrongCode)));
			}
			for (Future<MvcTestResult> attempt : attempts) {
				results.add(attempt.get(30, TimeUnit.SECONDS));
			}
		}
		finally {
			secrets.closeGate();
		}

		assertThat(secrets.reads()).as("the codes that core compared with the TOTP secret")
			.isLessThanOrEqualTo(DEFAULT_LIMIT);
		assertThat(results).as("the responses to the %d wrong TOTP codes", PARALLEL_CODES)
			.noneSatisfy(result -> assertThat(result.getResponse().getStatus()).isEqualTo(HttpStatus.OK.value()));
		for (MvcTestResult result : results) {
			boolean blocked = result.getResponse().getStatus() == HttpStatus.TOO_MANY_REQUESTS.value();
			LoginRequests.assertProblem(result, blocked ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.UNAUTHORIZED,
					blocked ? "totp-blocked" : "invalid-totp-code");
		}
		assertThat(results).as("the responses to the %d wrong TOTP codes", PARALLEL_CODES)
			.anySatisfy(result -> assertThat(result.getResponse().getStatus())
				.isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value()));
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
		MvcTestResult correct = LoginRequests.totpLogin(mvc, totpChallenge,
				TotpFixture.code(judy.totpSecret(), CLOCK.instant()));
		LoginRequests.assertProblem(correct, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	/**
	 * Stores a local OpenCelium user and turns on TOTP for it with the TOTP code of the time step of the clock. Then the
	 * clock goes 1 time step forward, so that the TOTP code of the time step of the clock is a code that core did not
	 * accept yet for the user.
	 */
	private TotpUser aUserWithTotpOn(String username) {
		UserFixture.aUser(username, PASSWORD).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, PASSWORD);
		assertThat(login).as("the login of %s before TOTP is on", username).hasStatusOk();
		String totpSecret = LoginRequests.turnOnTotpAndKeepTheSecret(mvc, LoginRequests.sessionJwtOf(login),
				CLOCK.instant());
		CLOCK.advance(TIME_STEP);
		UserDocument stored = mongo.findOne(query(where("username").is(username)), UserDocument.class);
		assertThat(stored).as("the stored user %s", username).isNotNull();
		assertThat(stored.totp()).as("the TOTP data of the user %s", username).isNotNull();
		return new TotpUser(stored.id(), username, totpSecret, stored.totp().secret());
	}

	/** The TOTP challenge of a login of the user with the correct password. */
	private String totpChallengeOfALogin(TotpUser user) {
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), PASSWORD);
		assertThat(login).as("the login of %s with the password", user.username()).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
	}

	/**
	 * A TOTP login that waits at the barrier, so that it starts together with the other TOTP logins of the barrier, and
	 * that tells the gate when it ended.
	 */
	private Callable<MvcTestResult> attemptAtTheSameTime(CyclicBarrier together, String totpChallenge, String code) {
		return () -> {
			try {
				together.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
				return LoginRequests.totpLogin(mvc, totpChallenge, code);
			}
			finally {
				secrets.requestEnded();
			}
		};
	}

	private long sessionsOf(TotpUser user) {
		return mongo.getCollection(SESSIONS).countDocuments(new Document("userId", user.id()));
	}

	/**
	 * A stored local OpenCelium user with TOTP on.
	 *
	 * @param totpSecret          the Base32 text of the TOTP secret, from which the test calculates the TOTP codes
	 * @param totpSecretReference the secret reference of the TOTP secret in the user document
	 */
	private record TotpUser(String id, String username, String totpSecret, SecretReference totpSecretReference) {

	}

	/** Puts the gate around the secret provider of the application, so that the test controls its reads. */
	@TestConfiguration(proxyBeanMethods = false)
	static class GateOnTheSecretProvider {

		@Bean
		static BeanPostProcessor gatedSecretProvider() {
			return new BeanPostProcessor() {

				@Override
				public Object postProcessAfterInitialization(Object bean, String beanName) {
					return bean instanceof SecretProvider provider && !(bean instanceof GatedSecretProvider)
							? new GatedSecretProvider(provider, TIMEOUT) : bean;
				}

			};
		}

	}

}
