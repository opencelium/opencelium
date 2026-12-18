package io.opencelium.core.auth.totp;

import java.nio.charset.StandardCharsets;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * The HTTP client ends a login with TOTP on with a recovery code in place of a TOTP code. An unused recovery code of the
 * user gives the session JWT and the refresh token of a new session, and the TOTP challenge stops. Each recovery code
 * has 1 use: after the use, the user document no longer names its secret, core deletes that secret, and a later login
 * with it gets the response of a wrong TOTP code, the problem {@code invalid-totp-code} with the status code 401. The
 * other recovery codes stay usable. Of 2 logins with the same recovery code at the same time, 1 starts a session at
 * most. A locked user gets {@code user-locked}.
 * <p>
 * A use is a login that starts a session: a recovery code that core refuses for another reason than the code itself
 * stays usable. This applies to a locked user, to the loser of 2 logins with 1 TOTP challenge and 2 recovery codes at
 * the same time, which gets {@code totp-challenge-ended}, and to the TOTP block.
 * <p>
 * Each wrong recovery code and each used recovery code counts for the TOTP block, together with the wrong TOTP codes,
 * and a correct recovery code sets the count to 0, also when core refuses it for a locked user. At the default limit
 * of 5, the fifth wrong code gets the problem {@code totp-blocked} with the status code 429, and for 15 minutes core
 * refuses each code of the user, also an unused recovery code, which then stays usable.
 * <p>
 * The clock of the application is the test clock. The start is near the real time, because MongoDB removes a challenge
 * record after its end by the real time. The test reads the stored user, the sessions and the secrets of the tenant
 * with the plain template, and a plaintext through the secret provider of the context.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpRecoveryLoginTest {

	private static final String USERS = "users";

	private static final String SESSIONS = "sessions";

	private static final String TOTP_CHALLENGES = "totp_challenges";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String SETTINGS = "settings";

	private static final String PASSWORD = "Recovery-Password-1";

	private static final int RECOVERY_CODES = 10;

	private static final int DEFAULT_LIMIT = 5;

	private static final Duration TIME_STEP = Duration.ofSeconds(30);

	private static final Duration TIME_OF_THE_BLOCK = Duration.ofMinutes(15);

	/** Each round uses 1 recovery code with 2 logins at the same time; more rounds give more orders of the 2. */
	private static final int PARALLEL_ROUNDS = 5;

	/** 10 seconds into a time step of 30 seconds, near the real time. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.MINUTES).plusSeconds(10);

	private static final MutableClock CLOCK = new MutableClock(START);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpRecoveryLoginTest.class, () -> dataDir);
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
	SecretProvider secrets;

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
	void totpLoginGivesTheSessionJwtAndTheRefreshTokenWhenTheCodeIsAnUnusedRecoveryCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, judy.recoveryCodes().getFirst());

		assertThat(totpLogin).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(totpLogin).bodyJson().hasPath("$.sessionJwt").hasPath("$.sessionJwtExpiresAt")
			.hasPath("$.refreshToken").hasPath("$.refreshTokenExpiresAt");
		MvcTestResult me = LoginRequests.me(mvc, LoginRequests.sessionJwtOf(totpLogin));
		assertThat(me).as("the current user of the session JWT").hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.id").isEqualTo(judy.id());
	}

	@Test
	void totpLoginStartsASessionThatTheRefreshTokenRefreshesWhenTheCodeIsAnUnusedRecoveryCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, judy.recoveryCodes().getFirst());

		assertThat(totpLogin).hasStatusOk();
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore + 1);
		MvcTestResult refresh = LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(totpLogin));
		assertThat(refresh).as("the refresh with the refresh token of the login with a recovery code").hasStatusOk();
	}

	@Test
	void totpLoginDeletesTheChallengeRecordWhenTheCodeIsAnUnusedRecoveryCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		assertThat(challengeRecords()).as("the challenge records after the login with the password").isOne();

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, judy.recoveryCodes().getFirst());

		assertThat(totpLogin).hasStatusOk();
		assertThat(challengeRecords()).as("the challenge records after the login with a recovery code").isZero();
	}

	@Test
	void totpLoginGivesTotpChallengeEndedWhenTheTotpChallengeComesAgainAfterALoginWithARecoveryCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		assertThat(LoginRequests.totpLogin(mvc, totpChallenge, judy.recoveryCodes().get(0)))
			.as("the login with the first recovery code").hasStatusOk();
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult second = LoginRequests.totpLogin(mvc, totpChallenge, judy.recoveryCodes().get(1));

		LoginRequests.assertProblem(second, HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesInvalidTotpCodeAndStartsNoSessionWhenAnEarlierLoginUsedTheRecoveryCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String recoveryCode = judy.recoveryCodes().getFirst();
		assertThat(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), recoveryCode))
			.as("the first login with the recovery code").hasStatusOk();
		String secondChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, secondChallenge, recoveryCode);

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTheTokensWhenTheCodeIsAnotherRecoveryCodeAfterAnEarlierLoginUsedOne() {
		TotpUser judy = aUserWithTotpOn("judy");
		assertThat(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), judy.recoveryCodes().get(0)))
			.as("the login with the first recovery code").hasStatusOk();

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy),
				judy.recoveryCodes().get(1));

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginRemovesTheUsedRecoveryCodeFromTheUserAndDeletesItsSecretWhenTheRecoveryCodeIsUnused() {
		TotpUser judy = aUserWithTotpOn("judy");
		String usedCode = judy.recoveryCodes().getFirst();
		List<String> unusedCodes = judy.recoveryCodes().subList(1, RECOVERY_CODES);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), usedCode);

		assertThat(totpLogin).hasStatusOk();
		UserDocument.Totp totp = totpOf(judy);
		List<SecretReference> references = totp.recoveryCodes();
		assertThat(references).as("the recovery codes of the user document").hasSize(RECOVERY_CODES - 1);
		List<String> keptCodes = references.stream().map(this::plaintextOf).toList();
		assertThat(keptCodes).as("the recovery codes that the user document names")
			.containsExactlyInAnyOrderElementsOf(unusedCodes);
		List<String> expectedSecretIds = new ArrayList<>(references.stream().map(SecretReference::id).toList());
		expectedSecretIds.add(totp.secret().id());
		assertThat(tenantSecretIds()).as("the secrets of the tenant")
			.containsExactlyInAnyOrderElementsOf(expectedSecretIds);
	}

	@Test
	void totpLoginGivesTheTokensOnceWhenTwoRequestsWithOneRecoveryCodeComeAtTheSameTime() throws Exception {
		TotpUser judy = aUserWithTotpOn("judy");
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int round = 1; round <= PARALLEL_ROUNDS; round++) {
				String recoveryCode = judy.recoveryCodes().get(round - 1);
				String firstChallenge = totpChallengeOfALogin(judy);
				String secondChallenge = totpChallengeOfALogin(judy);
				long sessionsBefore = sessionsOf(judy);
				var together = new CyclicBarrier(2);
				Future<MvcTestResult> first = threads.submit(attemptAtTheSameTime(together, firstChallenge,
						recoveryCode));
				Future<MvcTestResult> second = threads.submit(attemptAtTheSameTime(together, secondChallenge,
						recoveryCode));
				List<MvcTestResult> results = List.of(first.get(30, TimeUnit.SECONDS),
						second.get(30, TimeUnit.SECONDS));

				List<MvcTestResult> winners = results.stream()
					.filter(result -> result.getResponse().getStatus() == HttpStatus.OK.value())
					.toList();
				assertThat(winners).as("round %d: the logins with the recovery code that gave tokens", round)
					.hasSize(1);
				assertThat(LoginRequests.sessionJwtOf(winners.getFirst()))
					.as("round %d: the session JWT of the login that gave tokens", round).isNotBlank();
				MvcTestResult loser = results.stream().filter(result -> result != winners.getFirst()).findFirst()
					.orElseThrow();
				LoginRequests.assertProblem(loser, HttpStatus.UNAUTHORIZED, "invalid-totp-code");
				assertThat(sessionsOf(judy)).as("round %d: the sessions of the user", round)
					.isEqualTo(sessionsBefore + 1);
			}
		}
	}

	@Test
	void totpLoginGivesUserLockedAndStartsNoSessionWhenTheUserIsLockedAfterThePasswordAndTheRecoveryCodeIsUnused() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		setLocked(judy, true);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, judy.recoveryCodes().getFirst());

		LoginRequests.assertProblem(totpLogin, HttpStatus.FORBIDDEN, "user-locked");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTheTokensWhenARecoveryCodeThatTheLockRefusedComesAfterTheUnlock() {
		TotpUser judy = aUserWithTotpOn("judy");
		String recoveryCode = judy.recoveryCodes().getFirst();
		String totpChallenge = totpChallengeOfALogin(judy);
		setLocked(judy, true);
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, recoveryCode), HttpStatus.FORBIDDEN,
				"user-locked");
		setLocked(judy, false);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), recoveryCode);

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginGivesTotpChallengeEndedAndKeepsTheRecoveryCodeWhenTwoRecoveryCodesUseOneTotpChallengeAtOnce()
			throws Exception {
		TotpUser judy = aUserWithTotpOn("judy");
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int round = 1; round <= RECOVERY_CODES / 2; round++) {
				List<String> codes = judy.recoveryCodes().subList(2 * (round - 1), 2 * round);
				String totpChallenge = totpChallengeOfALogin(judy);
				long sessionsBefore = sessionsOf(judy);
				var together = new CyclicBarrier(2);
				Future<MvcTestResult> first = threads.submit(attemptAtTheSameTime(together, totpChallenge,
						codes.get(0)));
				Future<MvcTestResult> second = threads.submit(attemptAtTheSameTime(together, totpChallenge,
						codes.get(1)));
				List<MvcTestResult> results = List.of(first.get(30, TimeUnit.SECONDS),
						second.get(30, TimeUnit.SECONDS));

				List<Integer> winners = new ArrayList<>();
				for (int attempt = 0; attempt < results.size(); attempt++) {
					if (results.get(attempt).getResponse().getStatus() == HttpStatus.OK.value()) {
						winners.add(attempt);
					}
				}
				assertThat(winners).as("round %d: the logins with 1 TOTP challenge that gave tokens", round).hasSize(1);
				int loser = 1 - winners.getFirst();
				LoginRequests.assertProblem(results.get(loser), HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
				assertThat(sessionsOf(judy)).as("round %d: the sessions of the user", round)
					.isEqualTo(sessionsBefore + 1);
				MvcTestResult again = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), codes.get(loser));
				assertThat(again).as("round %d: the login with the recovery code of the request that lost", round)
					.hasStatusOk();
			}
		}
	}

	@Test
	void totpLoginGivesInvalidTotpCodeAndKeepsTheRecoveryCodeOfTheOtherUserWhenTheRecoveryCodeIsOfAnotherUser() {
		TotpUser judy = aUserWithTotpOn("judy");
		TotpUser mallory = aUserWithTotpOn("mallory");
		String codeOfMallory = mallory.recoveryCodes().getFirst();
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), codeOfMallory);

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		assertThat(sessionsOf(judy)).as("the sessions of judy").isEqualTo(sessionsBefore);
		assertThat(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(mallory), codeOfMallory))
			.as("the login of mallory with the own recovery code").hasStatusOk();
	}

	@Test
	void totpLoginGivesTotpBlockedWhenTheWrongRecoveryCodeReachesTheDefaultLimitOfFive() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(
					LoginRequests.totpLogin(mvc, totpChallenge, TotpFixture.wrongRecoveryCode(judy.recoveryCodes())),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallenge,
				TotpFixture.wrongRecoveryCode(judy.recoveryCodes()));

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTotpBlockedWhenTheUsedRecoveryCodeComesTheFifthTime() {
		TotpUser judy = aUserWithTotpOn("judy");
		String usedCode = judy.recoveryCodes().getFirst();
		assertThat(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), usedCode))
			.as("the login that uses the recovery code").hasStatusOk();
		String totpChallenge = totpChallengeOfALogin(judy);

		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, usedCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallenge, usedCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedWhenWrongTotpCodesAndWrongRecoveryCodesTogetherReachTheLimit() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		String wrongTotpCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());

		for (int wrong = 1; wrong <= 2; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongTotpCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		for (int wrong = 1; wrong <= 2; wrong++) {
			LoginRequests.assertProblem(
					LoginRequests.totpLogin(mvc, totpChallenge, TotpFixture.wrongRecoveryCode(judy.recoveryCodes())),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallenge,
				TotpFixture.wrongRecoveryCode(judy.recoveryCodes()));

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedOnlyAtTheFifthWrongCodeWhenAnUnusedRecoveryCodeSetTheCountToZero() {
		TotpUser judy = aUserWithTotpOn("judy");
		String wrongTotpCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		String firstChallenge = totpChallengeOfALogin(judy);
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, firstChallenge, wrongTotpCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		assertThat(LoginRequests.totpLogin(mvc, firstChallenge, judy.recoveryCodes().getFirst()))
			.as("the login with the recovery code after 4 wrong TOTP codes").hasStatusOk();
		String secondChallenge = totpChallengeOfALogin(judy);

		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, secondChallenge, wrongTotpCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		MvcTestResult fifth = LoginRequests.totpLogin(mvc, secondChallenge, wrongTotpCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedOnlyAtTheFifthWrongCodeWhenAnUnusedRecoveryCodeThatTheLockRefusedSetTheCountToZero() {
		TotpUser judy = aUserWithTotpOn("judy");
		String wrongTotpCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		String firstChallenge = totpChallengeOfALogin(judy);
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, firstChallenge, wrongTotpCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		setLocked(judy, true);
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, firstChallenge, judy.recoveryCodes().getFirst()),
				HttpStatus.FORBIDDEN, "user-locked");
		setLocked(judy, false);
		String secondChallenge = totpChallengeOfALogin(judy);

		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, secondChallenge, wrongTotpCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		MvcTestResult fifth = LoginRequests.totpLogin(mvc, secondChallenge, wrongTotpCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedAndStartsNoSessionWhenAnUnusedRecoveryCodeComesDuringTheBlock() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		startTheBlock(judy, totpChallenge);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, judy.recoveryCodes().getFirst());

		LoginRequests.assertProblem(totpLogin, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTheTokensWhenARecoveryCodeThatTheBlockRefusedComesAfterTheFifteenMinutes() {
		TotpUser judy = aUserWithTotpOn("judy");
		String recoveryCode = judy.recoveryCodes().getFirst();
		String totpChallenge = totpChallengeOfALogin(judy);
		startTheBlock(judy, totpChallenge);
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, recoveryCode),
				HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		CLOCK.advance(TIME_OF_THE_BLOCK.plusSeconds(1));

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), recoveryCode);

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	/**
	 * Stores a local OpenCelium user and turns on TOTP for it with the TOTP code of the time step of the clock. Then the
	 * clock goes 1 time step forward, so that the TOTP code of the time step of the clock is a code that core did not
	 * accept yet for the user.
	 */
	private TotpUser aUserWithTotpOn(String username) {
		UserDocument user = UserFixture.aUser(username, PASSWORD).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, PASSWORD);
		assertThat(login).as("the login of %s before TOTP is on", username).hasStatusOk();
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc,
				LoginRequests.sessionJwtOf(login), CLOCK.instant());
		assertThat(totpData.recoveryCodes()).as("the recovery codes of %s", username).hasSize(RECOVERY_CODES);
		CLOCK.advance(TIME_STEP);
		return new TotpUser(user.id(), username, totpData.totpSecret(), totpData.recoveryCodes());
	}

	/** The TOTP challenge of a login of the user with the correct password. */
	private String totpChallengeOfALogin(TotpUser user) {
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), PASSWORD);
		assertThat(login).as("the login of %s with the password", user.username()).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
	}

	/** Wrong TOTP codes up to the default limit: the fifth starts the TOTP block of the user. */
	private void startTheBlock(TotpUser user, String totpChallenge) {
		String wrongCode = TotpFixture.wrongCode(user.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
				HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	/** Locks or unlocks the user in the database, as an admin or the lock job does. */
	private void setLocked(TotpUser user, boolean locked) {
		mongo.updateFirst(query(where("username").is(user.username())), new Update().set("locked", locked), USERS);
	}

	/** A login that waits at the barrier, so that it starts together with the other login of the barrier. */
	private Callable<MvcTestResult> attemptAtTheSameTime(CyclicBarrier together, String totpChallenge, String code) {
		return () -> {
			together.await(10, TimeUnit.SECONDS);
			return LoginRequests.totpLogin(mvc, totpChallenge, code);
		};
	}

	private long sessionsOf(TotpUser user) {
		return mongo.getCollection(SESSIONS).countDocuments(new Document("userId", user.id()));
	}

	private long challengeRecords() {
		return mongo.getCollection(TOTP_CHALLENGES).countDocuments();
	}

	private UserDocument.Totp totpOf(TotpUser user) {
		UserDocument stored = mongo.findOne(query(where("username").is(user.username())), UserDocument.class);
		assertThat(stored).as("the stored user %s", user.username()).isNotNull();
		assertThat(stored.totp()).as("the TOTP data of the user %s", user.username()).isNotNull();
		return stored.totp();
	}

	/** The plaintext of a secret of the tenant, as text: a recovery code is a text of 10 digits. */
	private String plaintextOf(SecretReference reference) {
		byte[] plaintext = TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> secrets.read(reference));
		return new String(plaintext, StandardCharsets.US_ASCII);
	}

	private List<String> tenantSecretIds() {
		return mongo.getCollection(TENANT_SECRETS).find().map(secret -> String.valueOf(secret.get("_id")))
			.into(new ArrayList<>());
	}

	/**
	 * A stored local OpenCelium user with TOTP on.
	 *
	 * @param totpSecret    the Base32 text of the TOTP secret, from which the test calculates the TOTP codes
	 * @param recoveryCodes the 10 recovery codes of the confirm response
	 */
	private record TotpUser(String id, String username, String totpSecret, List<String> recoveryCodes) {

	}

}
