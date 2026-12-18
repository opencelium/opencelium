package io.opencelium.core.auth.totp;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.AuthError;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fixture.TokenFixture;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * When TOTP is on, a login with the correct password gives a TOTP challenge, and the HTTP client ends the login with
 * that TOTP challenge and a TOTP code. A correct TOTP code gives the session JWT and the refresh token of a new session,
 * and the TOTP challenge stops: a second use gets the problem {@code totp-challenge-ended}, also when 2 uses with 2
 * correct TOTP codes come at the same time. A wrong TOTP code, also a TOTP code that core accepted before for the user,
 * gets the problem {@code invalid-totp-code} with the status code 401 and starts no session, and the TOTP challenge
 * stays valid. A TOTP challenge that core does not know, or that comes after its 5 minutes, gets
 * {@code totp-challenge-ended}. So does the TOTP challenge of a user that is deleted after the password: the HTTP client
 * starts the login again, no other error code fits, and the next login with the password gets the response of a wrong
 * name or password. A user that is locked after the password gets {@code user-locked}. A body that is not JSON, that
 * lacks a value, or that has a value longer than 256 characters gets {@code bad-request}. The endpoint is open and
 * ignores a bearer token, as the login does.
 * <p>
 * Each wrong TOTP code, also a used one, counts for the TOTP block of the user, in each TOTP challenge and also when
 * wrong TOTP codes come at the same time, and a correct TOTP code sets the count to 0. The wrong code that reaches the
 * limit gets the problem {@code totp-blocked} with the status code 429, and for 15 minutes core refuses each code of
 * the user with it, also a correct one. After the 15 minutes the count is 0. The limit is the setting
 * {@code totp.max-wrong-codes}, 5 by default; a change through the settings API applies at the next wrong code. The
 * block of 1 user does not stop the login of another user, and the open sessions of the blocked user continue.
 * <p>
 * The clock of the application is the test clock, so the TOTP code of a test is the code of the time step of that
 * clock, as the authenticator app calculates it. The start is near the real time, because MongoDB removes a challenge
 * record after its end by the real time: a record with an end in the past could go before the test sends its TOTP
 * challenge. The test reads the sessions and the challenge records with the plain template.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpLoginTest {

	private static final String USERS = "users";

	private static final String SESSIONS = "sessions";

	private static final String TOTP_CHALLENGES = "totp_challenges";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String SETTINGS = "settings";

	private static final String PASSWORD = "Totp-Password-1";

	private static final Duration TIME_STEP = Duration.ofSeconds(30);

	private static final Duration LIFE_OF_A_TOTP_CHALLENGE = Duration.ofMinutes(5);

	private static final Duration TIME_OF_THE_BLOCK = Duration.ofMinutes(15);

	/** The default of the setting {@code totp.max-wrong-codes}. */
	private static final int DEFAULT_LIMIT = 5;

	/** The longest value that core reads from a body; a longer one makes the body not valid. */
	private static final int MAX_LENGTH = 256;

	/** Each round is a new TOTP challenge with 2 uses at the same time; more rounds give more orders of the 2. */
	private static final int PARALLEL_ROUNDS = 10;

	/**
	 * Each round is a new TOTP challenge with 5 wrong TOTP codes at the same time; more rounds give more orders of the
	 * 5. Each round ends with the block, so the next round starts 15 minutes later.
	 */
	private static final int BLOCK_ROUNDS = 5;

	/** 10 seconds into a time step of 30 seconds, near the real time. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.MINUTES).plusSeconds(10);

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpLoginTest.class, () -> dataDir);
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
	void loginKeepsAChallengeRecordWithoutTheTotpChallengeWhenTotpIsOn() {
		TotpUser judy = aUserWithTotpOn("judy");

		String totpChallenge = totpChallengeOfALogin(judy);

		List<Document> records = challengeRecords();
		assertThat(records).as("the challenge records").hasSize(1);
		Document record = records.getFirst();
		assertThat(record.getString(TenantDocument.TENANT_ID)).as("the tenant of the challenge record")
			.isEqualTo(TenantId.SELF_HOST.value());
		assertThat(record.toJson()).as("the challenge record").contains(judy.id()).doesNotContain(totpChallenge);
	}

	@Test
	void totpLoginGivesTheSessionJwtAndTheRefreshTokenWhenTheTotpCodeIsCorrect() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		assertThat(totpLogin).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(totpLogin).bodyJson().hasPath("$.sessionJwt").hasPath("$.sessionJwtExpiresAt")
			.hasPath("$.refreshToken").hasPath("$.refreshTokenExpiresAt");
		MvcTestResult me = LoginRequests.me(mvc, LoginRequests.sessionJwtOf(totpLogin));
		assertThat(me).as("the current user of the session JWT").hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.id").isEqualTo(judy.id());
	}

	@Test
	void totpLoginStartsASessionThatTheRefreshTokenRefreshesWhenTheTotpCodeIsCorrect() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		assertThat(totpLogin).hasStatusOk();
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore + 1);
		MvcTestResult refresh = LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(totpLogin));
		assertThat(refresh).as("the refresh with the refresh token of the TOTP login").hasStatusOk();
	}

	@Test
	void totpLoginGivesTheTokensWhenTheTotpCodeIsTheCodeOfTheTimeStepBefore() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		String codeOfTheApp = codeOfTheApp(judy);
		CLOCK.advance(TIME_STEP);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp);

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginGivesTheTokensWhenTheRequestCarriesAnInvalidBearerToken() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		String invalid = TokenFixture.resignedWithANewKey(judy.sessionJwt());

		MvcTestResult totpLogin = mvc.post().uri(LoginRequests.TOTP_LOGIN_PATH)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + invalid)
			.contentType(MediaType.APPLICATION_JSON)
			.content(LoginRequests.totpLoginBody(totpChallenge, codeOfTheApp(judy)))
			.exchange();

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginGivesUserLockedAndStartsNoSessionWhenTheUserIsLockedAfterThePassword() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		mongo.updateFirst(query(where("username").is(judy.username())), new Update().set("locked", true), USERS);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		LoginRequests.assertProblem(totpLogin, HttpStatus.FORBIDDEN, "user-locked");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTotpChallengeEndedWhenTheTotpChallengeComesASecondTime() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		String code = codeOfTheApp(judy);
		assertThat(LoginRequests.totpLogin(mvc, totpChallenge, code)).as("the first TOTP login").hasStatusOk();
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult second = LoginRequests.totpLogin(mvc, totpChallenge, code);

		LoginRequests.assertProblem(second, HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTotpChallengeEndedWhenTheTotpChallengeComesASecondTimeWithAnUnusedTotpCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		assertThat(LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy))).as("the first TOTP login")
			.hasStatusOk();
		CLOCK.advance(TIME_STEP);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult second = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		LoginRequests.assertProblem(second, HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginDeletesTheChallengeRecordWhenTheTotpCodeIsCorrect() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		assertThat(challengeRecords()).as("the challenge records after the login with the password").hasSize(1);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		assertThat(totpLogin).hasStatusOk();
		assertThat(challengeRecords()).as("the challenge records after the TOTP login").isEmpty();
	}

	@Test
	void totpLoginGivesTheTokensOnceWhenTwoRequestsWithOneTotpChallengeComeAtTheSameTime() throws Exception {
		TotpUser judy = aUserWithTotpOn("judy");
		byte[] secret = TotpFixture.secretBytes(judy.totpSecret());
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int round = 1; round <= PARALLEL_ROUNDS; round++) {
				String totpChallenge = totpChallengeOfALogin(judy);
				// 2 codes that core accepts, so that only the 1 use of the TOTP challenge lets 1 of the 2 win: the code
				// of the time step of the clock, and the code of the step after it.
				long step = TotpFixture.timeStep(CLOCK.instant());
				String codeOfTheStep = TotpFixture.codeOfTimeStep(secret, step);
				String codeOfTheNextStep = TotpFixture.codeOfTimeStep(secret, step + 1);
				long sessionsBefore = sessionsOf(judy);
				var together = new CyclicBarrier(2);
				Future<MvcTestResult> first = threads.submit(attemptAtTheSameTime(together, totpChallenge,
						codeOfTheStep));
				Future<MvcTestResult> second = threads.submit(attemptAtTheSameTime(together, totpChallenge,
						codeOfTheNextStep));
				List<MvcTestResult> results = List.of(first.get(30, TimeUnit.SECONDS),
						second.get(30, TimeUnit.SECONDS));

				List<MvcTestResult> winners = results.stream()
					.filter(result -> result.getResponse().getStatus() == HttpStatus.OK.value())
					.toList();
				assertThat(winners).as("round %d: the TOTP logins that gave tokens", round).hasSize(1);
				assertThat(LoginRequests.sessionJwtOf(winners.getFirst()))
					.as("round %d: the session JWT of the TOTP login that gave tokens", round).isNotBlank();
				MvcTestResult loser = results.stream().filter(result -> result != winners.getFirst()).findFirst()
					.orElseThrow();
				assertThat(loser).as("round %d: the other TOTP login", round).hasStatus(HttpStatus.UNAUTHORIZED);
				assertThat(loser).bodyJson().doesNotHavePath("$.sessionJwt").doesNotHavePath("$.refreshToken");
				assertThat(sessionsOf(judy)).as("round %d: the sessions of the user", round)
					.isEqualTo(sessionsBefore + 1);
				// The next round uses 2 time steps that no round used.
				CLOCK.advance(TIME_STEP.multipliedBy(2));
			}
		}
	}

	@Test
	void totpLoginGivesTotpChallengeEndedAndStartsNoSessionWhenTheUserIsDeletedAfterThePassword() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		mongo.remove(query(where("username").is(judy.username())), USERS);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesInvalidTotpCodeAndStartsNoSessionWhenTheTotpCodeIsWrong() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge,
				TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant()));

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTheTokensWhenACorrectTotpCodeFollowsAWrongOne() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		MvcTestResult wrong = LoginRequests.totpLogin(mvc, totpChallenge,
				TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant()));
		LoginRequests.assertProblem(wrong, HttpStatus.UNAUTHORIZED, "invalid-totp-code");

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginGivesInvalidTotpCodeAndStartsNoSessionWhenTheConfirmationOfTheSetupUsedTheTotpCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);
		// The confirmation used the code of the time step of the start; the clock is 1 time step later.
		String usedCode = TotpFixture.code(judy.totpSecret(), START);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, usedCode);

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesInvalidTotpCodeAndStartsNoSessionWhenAnEarlierLoginUsedTheTotpCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String code = codeOfTheApp(judy);
		assertThat(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), code)).as("the first TOTP login")
			.hasStatusOk();
		String secondChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, secondChallenge, code);

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesInvalidTotpCodeWhenTheTotpCodeIsOfTheTotpSecretOfAnotherUser() {
		TotpUser judy = aUserWithTotpOn("judy");
		TotpUser mallory = aUserWithTotpOn("mallory");
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(mallory));

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTheTokensWhenTheTotpChallengeComesOneSecondBeforeTheEndOfItsFiveMinutes() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		CLOCK.advance(LIFE_OF_A_TOTP_CHALLENGE.minusSeconds(1));

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginGivesTotpChallengeEndedAndStartsNoSessionWhenTheTotpChallengeComesOneSecondAfterItsFiveMinutes() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		CLOCK.advance(LIFE_OF_A_TOTP_CHALLENGE.plusSeconds(1));
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTotpChallengeEndedWhenTheTotpChallengeIsUnknown() {
		TotpUser judy = aUserWithTotpOn("judy");
		totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, aRandomValue(), codeOfTheApp(judy));

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatAreNotValid")
	void totpLoginGivesBadRequestWhenTheBodyIsNotValid(String kind, String body) {
		MvcTestResult totpLogin = LoginRequests.totpLoginWithBody(mvc, body);

		LoginRequests.assertProblem(totpLogin, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(totpLogin).bodyJson().extractingPath("$.detail")
			.isEqualTo(AuthError.BAD_TOTP_LOGIN_REQUEST.problem().getDetail());
	}

	/** The name of each kind, and a body of that kind; no value of a body needs a JSON escape. */
	static Stream<Arguments> bodiesThatAreNotValid() {
		String totpChallenge = aRandomValue();
		return Stream.of(arguments("a text that is not JSON", "this is not JSON"),
				arguments("no TOTP challenge", "{\"code\": \"123456\"}"),
				arguments("no code", "{\"totpChallenge\": \"" + totpChallenge + "\"}"),
				arguments("a TOTP challenge longer than 256 characters",
						LoginRequests.totpLoginBody("c".repeat(MAX_LENGTH + 1), "123456")),
				arguments("a code longer than 256 characters",
						LoginRequests.totpLoginBody(totpChallenge, "7".repeat(MAX_LENGTH + 1))));
	}

	@Test
	void totpLoginGivesBadRequestWhenTheBodyIsAForm() {
		MvcTestResult totpLogin = mvc.post().uri(LoginRequests.TOTP_LOGIN_PATH)
			.contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.content("totpChallenge=" + aRandomValue() + "&code=123456")
			.exchange();

		LoginRequests.assertProblem(totpLogin, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(totpLogin).bodyJson().extractingPath("$.detail")
			.isEqualTo(AuthError.BAD_TOTP_LOGIN_REQUEST.problem().getDetail());
	}

	@Test
	void totpLoginGivesTotpBlockedWhenTheWrongTotpCodeReachesTheDefaultLimitOfFive() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		long sessionsBefore = sessionsOf(judy);
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}

		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallenge, wrongCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTotpBlockedWhenAUsedTotpCodeIsTheFifthWrongCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		// The confirmation used the code of the time step of the start; the clock is 1 time step later.
		String usedCode = TotpFixture.code(judy.totpSecret(), START);

		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallenge, usedCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedAndStartsNoSessionWhenTheTotpCodeIsCorrectDuringTheBlock() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		startTheBlock(judy, totpChallenge);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		LoginRequests.assertProblem(totpLogin, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTotpBlockedOnlyAtTheFifthWrongCodeWhenACorrectTotpCodeSetTheCountToZero() {
		TotpUser judy = aUserWithTotpOn("judy");
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		String firstChallenge = totpChallengeOfALogin(judy);
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, firstChallenge, wrongCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		assertThat(LoginRequests.totpLogin(mvc, firstChallenge, codeOfTheApp(judy)))
			.as("the login with the correct TOTP code after 4 wrong codes").hasStatusOk();
		String secondChallenge = totpChallengeOfALogin(judy);
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, secondChallenge, wrongCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}

		MvcTestResult fifth = LoginRequests.totpLogin(mvc, secondChallenge, wrongCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedWhenTheWrongTotpCodesOfThreeTotpChallengesReachTheLimit() {
		TotpUser judy = aUserWithTotpOn("judy");
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		for (int challenge = 1; challenge <= 2; challenge++) {
			String totpChallenge = totpChallengeOfALogin(judy);
			for (int wrong = 1; wrong <= 2; wrong++) {
				LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
						HttpStatus.UNAUTHORIZED, "invalid-totp-code");
			}
		}

		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), wrongCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedWhenACorrectTotpCodeComesWithANewTotpChallengeOneSecondBeforeTheEndOfTheBlock() {
		TotpUser judy = aUserWithTotpOn("judy");
		startTheBlock(judy, totpChallengeOfALogin(judy));
		CLOCK.advance(TIME_OF_THE_BLOCK.minusSeconds(1));
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		LoginRequests.assertProblem(totpLogin, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void totpLoginGivesTheTokensWhenACorrectTotpCodeComesWithANewTotpChallengeOneSecondAfterTheFifteenMinutes() {
		TotpUser judy = aUserWithTotpOn("judy");
		startTheBlock(judy, totpChallengeOfALogin(judy));
		CLOCK.advance(TIME_OF_THE_BLOCK.plusSeconds(1));

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), codeOfTheApp(judy));

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginGivesInvalidTotpCodeUntilTheFifthWrongCodeWhenTheFifteenMinutesOfTheBlockEnded() {
		TotpUser judy = aUserWithTotpOn("judy");
		startTheBlock(judy, totpChallengeOfALogin(judy));
		CLOCK.advance(TIME_OF_THE_BLOCK.plusSeconds(1));
		String totpChallenge = totpChallengeOfALogin(judy);
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}

		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallenge, wrongCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTheTokensAfterTheFifteenMinutesWhenAWrongTotpCodeCameDuringTheBlock() {
		TotpUser judy = aUserWithTotpOn("judy");
		startTheBlock(judy, totpChallengeOfALogin(judy));
		CLOCK.advance(Duration.ofMinutes(10));
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy),
				TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant())), HttpStatus.TOO_MANY_REQUESTS,
				"totp-blocked");
		CLOCK.advance(TIME_OF_THE_BLOCK.minus(Duration.ofMinutes(10)).plusSeconds(1));

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), codeOfTheApp(judy));

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginGivesTotpBlockedAtTheSecondWrongTotpCodeWhenAnAdminSetsTheLimitToTwo() {
		TotpUser judy = aUserWithTotpOn("judy");
		setTheLimit(2);
		String totpChallenge = totpChallengeOfALogin(judy);
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode), HttpStatus.UNAUTHORIZED,
				"invalid-totp-code");

		MvcTestResult second = LoginRequests.totpLogin(mvc, totpChallenge, wrongCode);
		MvcTestResult correct = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));

		LoginRequests.assertProblem(second, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		LoginRequests.assertProblem(correct, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedAtTheSecondWrongTotpCodeWhenAnAdminLowersTheLimitToTwoAfterTheFirst() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode), HttpStatus.UNAUTHORIZED,
				"invalid-totp-code");
		setTheLimit(2);

		MvcTestResult second = LoginRequests.totpLogin(mvc, totpChallenge, wrongCode);

		LoginRequests.assertProblem(second, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedToACorrectTotpCodeWhenFiveWrongTotpCodesCameAtTheSameTime() throws Exception {
		TotpUser judy = aUserWithTotpOn("judy");
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int round = 1; round <= BLOCK_ROUNDS; round++) {
				String totpChallenge = totpChallengeOfALogin(judy);
				String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
				var together = new CyclicBarrier(DEFAULT_LIMIT);
				List<Future<MvcTestResult>> attempts = new ArrayList<>();
				for (int wrong = 1; wrong <= DEFAULT_LIMIT; wrong++) {
					attempts.add(threads.submit(attemptAtTheSameTime(together, totpChallenge, wrongCode)));
				}
				List<MvcTestResult> results = new ArrayList<>();
				for (Future<MvcTestResult> attempt : attempts) {
					results.add(attempt.get(30, TimeUnit.SECONDS));
				}

				// The 5 wrong codes count 1 after the other: the first 4 stay below the limit, and the fifth reaches it.
				assertThat(results.stream().map(result -> result.getResponse().getStatus()).toList())
					.as("round %d: the status codes of the 5 wrong TOTP codes", round)
					.containsExactlyInAnyOrder(401, 401, 401, 401, 429);
				for (MvcTestResult result : results) {
					boolean blocked = result.getResponse().getStatus() == HttpStatus.TOO_MANY_REQUESTS.value();
					LoginRequests.assertProblem(result, blocked ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.UNAUTHORIZED,
							blocked ? "totp-blocked" : "invalid-totp-code");
				}
				long sessionsBefore = sessionsOf(judy);
				MvcTestResult correct = LoginRequests.totpLogin(mvc, totpChallenge, codeOfTheApp(judy));
				LoginRequests.assertProblem(correct, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
				assertThat(sessionsOf(judy)).as("round %d: the sessions of the user", round).isEqualTo(sessionsBefore);
				// The next round starts after the block, with the count at 0 and a time step that no round used.
				CLOCK.advance(TIME_OF_THE_BLOCK.plusSeconds(1));
			}
		}
	}

	@Test
	void totpLoginGivesTheTokensToAnotherUserWhenTheTotpBlockOfOneUserStarted() {
		TotpUser judy = aUserWithTotpOn("judy");
		TotpUser mallory = aUserWithTotpOn("mallory");
		startTheBlock(judy, totpChallengeOfALogin(judy));

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(mallory),
				codeOfTheApp(mallory));

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void refreshAndMeAcceptTheOpenSessionOfTheUserWhenTheTotpBlockOfTheUserStarted() {
		TotpUser judy = aUserWithTotpOn("judy");
		MvcTestResult session = LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), codeOfTheApp(judy));
		assertThat(session).as("the TOTP login before the block").hasStatusOk();
		startTheBlock(judy, totpChallengeOfALogin(judy));

		MvcTestResult me = LoginRequests.me(mvc, LoginRequests.sessionJwtOf(session));
		MvcTestResult refresh = LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(session));

		assertThat(me).as("the current user of the session JWT of the open session").hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.id").isEqualTo(judy.id());
		assertThat(refresh).as("the refresh of the open session").hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(refresh)).isNotBlank();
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
		String sessionJwt = LoginRequests.sessionJwtOf(login);
		String totpSecret = LoginRequests.turnOnTotpAndKeepTheSecret(mvc, sessionJwt, CLOCK.instant());
		CLOCK.advance(TIME_STEP);
		return new TotpUser(user.id(), username, totpSecret, sessionJwt);
	}

	/** The TOTP challenge of a login of the user with the correct password. */
	private String totpChallengeOfALogin(TotpUser user) {
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), PASSWORD);
		assertThat(login).as("the login of %s with the password", user.username()).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
	}

	/**
	 * Wrong TOTP codes with the TOTP challenge up to the default limit: the first 4 get {@code invalid-totp-code}, and
	 * the fifth starts the TOTP block of the user.
	 */
	private void startTheBlock(TotpUser user, String totpChallenge) {
		String wrongCode = TotpFixture.wrongCode(user.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
				HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	/** The default admin changes the setting {@code totp.max-wrong-codes} through the settings API. */
	private void setTheLimit(int limit) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody("totp.max-wrong-codes", String.valueOf(limit)));
		assertThat(change).as("the change of the setting totp.max-wrong-codes to %d", limit).hasStatusOk();
	}

	/** A TOTP login that waits at the barrier, so that it starts together with the other TOTP login of the barrier. */
	private Callable<MvcTestResult> attemptAtTheSameTime(CyclicBarrier together, String totpChallenge, String code) {
		return () -> {
			together.await(10, TimeUnit.SECONDS);
			return LoginRequests.totpLogin(mvc, totpChallenge, code);
		};
	}

	/** The TOTP code that the authenticator app of the user shows at the time of the test clock. */
	private static String codeOfTheApp(TotpUser user) {
		return TotpFixture.code(user.totpSecret(), CLOCK.instant());
	}

	/** A value of 32 random bytes in the base64url form, the form of a value that core does not know. */
	private static String aRandomValue() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private long sessionsOf(TotpUser user) {
		return mongo.getCollection(SESSIONS).countDocuments(new Document("userId", user.id()));
	}

	private List<Document> challengeRecords() {
		return mongo.getCollection(TOTP_CHALLENGES).find().into(new ArrayList<>());
	}

	/**
	 * A stored local OpenCelium user with TOTP on.
	 *
	 * @param totpSecret the Base32 text of the TOTP secret, from which the test calculates the TOTP codes
	 * @param sessionJwt the session JWT of the login before TOTP was on
	 */
	private record TotpUser(String id, String username, String totpSecret, String sessionJwt) {

	}

}
