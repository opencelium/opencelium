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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.auth.AuthError;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * A local OpenCelium user with TOTP on turns TOTP off with its session JWT, its password and a code: a TOTP code of the
 * authenticator app or an unused recovery code. The response has the status code 204 and no body, and core deletes the
 * TOTP data: the user document holds no TOTP data, and the tenant keeps no secret of the TOTP secret or of a recovery
 * code of the user. After that, the current user shows TOTP off, a login with the password alone gives a session JWT,
 * a TOTP challenge of an earlier login starts no session, and a new TOTP setup is possible. The TOTP data of another
 * user stays.
 * <p>
 * A wrong password, a wrong TOTP code, a TOTP code that core accepted before, a wrong recovery code, a used recovery
 * code and a recovery code of another user get the problem {@code invalid-credentials} with the status code 400, not
 * 401, because a 401 means a session JWT that is not valid, and TOTP stays on. Core examines the password first: a
 * wrong password does not use the code of the request, and it does not count for the TOTP block. Each wrong code
 * counts for the TOTP block, together with the wrong codes of the logins with TOTP on, and also when wrong codes come
 * at the same time. The wrong code that reaches the limit of the setting {@code totp.max-wrong-codes}, 5 by default,
 * gets the problem {@code totp-blocked} with the status code 429, and for 15 minutes core refuses each code of the user
 * with it, also a correct one, and TOTP stays on. A user without TOTP on, also a user with an unconfirmed setup, gets
 * the problem {@code totp-off}. A body that is not JSON, that lacks a value, or that has a value longer than 256
 * characters gets the problem {@code bad-request}. A request without a session JWT gets the status code 401.
 * <p>
 * The clock of the application is the test clock, so the TOTP code of a test is the code of the time step of that
 * clock, as the authenticator app calculates it. The start is near the real time, because MongoDB removes a challenge
 * record after its end by the real time. A session JWT ends 15 minutes after the login by the test clock, so a case
 * that goes past that time refreshes the session first; a refresh needs no TOTP code. The test reads the stored user,
 * the sessions and the secrets of the tenant with the plain template.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpDisableEndpointTest {

	private static final String USERS = "users";

	private static final String SESSIONS = "sessions";

	private static final String TOTP_CHALLENGES = "totp_challenges";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String SETTINGS = "settings";

	private static final String PASSWORD = "Disable-Password-1";

	private static final String WRONG_PASSWORD = "Wrong-Password-1";

	private static final int RECOVERY_CODES = 10;

	/** The default of the setting {@code totp.max-wrong-codes}. */
	private static final int DEFAULT_LIMIT = 5;

	/** The longest value that core reads from a body; a longer one makes the body not valid. */
	private static final int MAX_LENGTH = 256;

	private static final Duration TIME_STEP = Duration.ofSeconds(30);

	private static final Duration TIME_OF_THE_BLOCK = Duration.ofMinutes(15);

	/**
	 * Each round sends 5 wrong codes at the same time; more rounds give more orders of the 5. Each round ends with the
	 * block, so the next round starts 15 minutes later.
	 */
	private static final int BLOCK_ROUNDS = 5;

	/** 10 seconds into a time step of 30 seconds, near the real time. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.MINUTES).plusSeconds(10);

	private static final MutableClock CLOCK = new MutableClock(START);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpDisableEndpointTest.class, () -> dataDir);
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
	void resetTheClockTheUsersTheSettingsTheSecretsTheSessionsAndTheChallengeRecords() {
		CLOCK.set(START);
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), USERS);
		mongo.getCollection(SETTINGS).deleteMany(new Document());
		mongo.getCollection(TENANT_SECRETS).deleteMany(new Document());
		mongo.getCollection(SESSIONS).deleteMany(new Document());
		mongo.getCollection(TOTP_CHALLENGES).deleteMany(new Document());
	}

	@Test
	void disableGivesNoContentWhenThePasswordAndTheTotpCodeAreCorrect() {
		TotpUser judy = aUserWithTotpOn("judy");

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy));

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(disable).bodyText().isEmpty();
	}

	@Test
	void disableDeletesTheTotpDataWhenThePasswordAndTheTotpCodeAreCorrect() {
		TotpUser judy = aUserWithTotpOn("judy");
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the disable").hasSize(1 + RECOVERY_CODES);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy));

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(judy.username()).totp()).as("the TOTP data of the user document").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant after the disable").isEmpty();
	}

	@Test
	void disableDeletesTheTotpDataWhenThePasswordAndAnUnusedRecoveryCodeAreCorrect() {
		TotpUser judy = aUserWithTotpOn("judy");
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the disable").hasSize(1 + RECOVERY_CODES);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD,
				judy.recoveryCodes().getFirst());

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(disable).bodyText().isEmpty();
		assertThat(storedUser(judy.username()).totp()).as("the TOTP data of the user document").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant after the disable").isEmpty();
	}

	@Test
	void meShowsTotpOffWhenTheUserTurnedOffTotp() {
		TotpUser judy = aUserWithTotpOn("judy");
		assertThat(totpOnOf(judy.sessionJwt())).as("TOTP of the user before the disable").isTrue();

		assertThat(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy)))
			.as("the disable").hasStatus(HttpStatus.NO_CONTENT);

		assertThat(totpOnOf(judy.sessionJwt())).as("TOTP of the user after the disable").isFalse();
	}

	@Test
	void loginGivesTheSessionJwtWithThePasswordAloneWhenTheUserTurnedOffTotp() {
		TotpUser judy = aUserWithTotpOn("judy");
		assertThat(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy)))
			.as("the disable").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult login = LoginRequests.logIn(mvc, judy.username(), PASSWORD);

		assertThat(login).hasStatusOk();
		assertThat(login).bodyJson().hasPath("$.sessionJwt").hasPath("$.refreshToken")
			.doesNotHavePath("$.totpChallenge");
		assertThat(LoginRequests.sessionJwtOf(login)).isNotBlank();
	}

	@Test
	void setupGivesANewTotpSecretWhenTheUserTurnedOffTotp() {
		TotpUser judy = aUserWithTotpOn("judy");
		LoginRequests.assertProblem(LoginRequests.totpSetup(mvc, judy.sessionJwt()), HttpStatus.CONFLICT, "totp-on");
		assertThat(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy)))
			.as("the disable").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult setup = LoginRequests.totpSetup(mvc, judy.sessionJwt());

		assertThat(setup).hasStatusOk();
		assertThat(LoginRequests.totpSecretOf(setup)).as("the TOTP secret of the new setup")
			.isNotEqualTo(judy.totpSecret());
	}

	@Test
	void totpLoginGivesTotpChallengeEndedAndStartsNoSessionWhenTheUserTurnedOffTotpAfterThePassword() {
		TotpUser judy = aUserWithTotpOn("judy");
		String totpChallenge = totpChallengeOfALogin(judy);
		assertThat(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy)))
			.as("the disable").hasStatus(HttpStatus.NO_CONTENT);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, judy.recoveryCodes().getFirst());

		LoginRequests.assertProblem(totpLogin, HttpStatus.UNAUTHORIZED, "totp-challenge-ended");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void disableKeepsTheTotpDataOfAnotherUserWhenAUserTurnsOffTotp() {
		TotpUser judy = aUserWithTotpOn("judy");
		TotpUser mallory = aUserWithTotpOn("mallory");
		UserDocument.Totp totpOfMallory = totpOf(mallory);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy));

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertTotpStaysOn(mallory, totpOfMallory);
		assertThat(tenantSecretIds()).as("the secrets of the tenant")
			.containsExactlyInAnyOrderElementsOf(secretIdsOf(totpOfMallory));
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTotpOnWhenThePasswordIsWrong() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), WRONG_PASSWORD, codeOfTheApp(judy));

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTotpOnWhenThePasswordHas256Characters() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), "p".repeat(MAX_LENGTH),
				codeOfTheApp(judy));

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableTurnsOffTotpWithTheTotpCodeWhenAnEarlierRequestWithAWrongPasswordGaveIt() {
		TotpUser judy = aUserWithTotpOn("judy");
		String code = codeOfTheApp(judy);
		LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), WRONG_PASSWORD, code),
				HttpStatus.BAD_REQUEST, "invalid-credentials");

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, code);

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(judy.username()).totp()).as("the TOTP data of the user document").isNull();
	}

	@Test
	void disableTurnsOffTotpWithTheRecoveryCodeWhenAnEarlierRequestWithAWrongPasswordGaveIt() {
		TotpUser judy = aUserWithTotpOn("judy");
		String recoveryCode = judy.recoveryCodes().getFirst();
		LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), WRONG_PASSWORD, recoveryCode),
				HttpStatus.BAD_REQUEST, "invalid-credentials");

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, recoveryCode);

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(judy.username()).totp()).as("the TOTP data of the user document").isNull();
	}

	@Test
	void disableTurnsOffTotpWhenFiveRequestsWithAWrongPasswordAndAWrongCodeCameBefore() {
		TotpUser judy = aUserWithTotpOn("judy");
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong <= DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), WRONG_PASSWORD, wrongCode),
					HttpStatus.BAD_REQUEST, "invalid-credentials");
		}

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy));

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(judy.username()).totp()).as("the TOTP data of the user document").isNull();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatAreNotValid")
	void disableGivesBadRequestAndKeepsTotpOnWhenTheBodyIsNotValid(String kind, String body) {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);

		MvcTestResult disable = LoginRequests.totpDisableWithBody(mvc, judy.sessionJwt(), body);

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(disable).bodyJson().extractingPath("$.detail")
			.isEqualTo(AuthError.BAD_DISABLE_REQUEST.problem().getDetail());
		assertTotpStaysOn(judy, before);
	}

	/** The name of each kind, and a body of that kind; no value of a body needs a JSON escape. */
	static Stream<Arguments> bodiesThatAreNotValid() {
		return Stream.of(arguments("a text that is not JSON", "this is not JSON"),
				arguments("no password", "{\"code\": \"123456\"}"),
				arguments("no code", "{\"password\": \"" + PASSWORD + "\"}"),
				arguments("a password longer than 256 characters",
						LoginRequests.totpDisableBody("p".repeat(MAX_LENGTH + 1), "123456")),
				arguments("a code longer than 256 characters",
						LoginRequests.totpDisableBody(PASSWORD, "7".repeat(MAX_LENGTH + 1))));
	}

	@Test
	void disableGivesBadRequestAndKeepsTotpOnWhenTheBodyIsAForm() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);

		MvcTestResult disable = mvc.post().uri(LoginRequests.TOTP_DISABLE_PATH)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + judy.sessionJwt())
			.contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.content("password=" + PASSWORD + "&code=" + codeOfTheApp(judy))
			.exchange();

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(disable).bodyJson().extractingPath("$.detail")
			.isEqualTo(AuthError.BAD_DISABLE_REQUEST.problem().getDetail());
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTotpOnWhenTheTotpCodeIsWrong() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD,
				TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant()));

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTotpOnWhenTheConfirmationOfTheSetupUsedTheTotpCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);
		// The confirmation used the code of the time step of the start; the clock is 1 time step later.
		String usedCode = TotpFixture.code(judy.totpSecret(), START);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, usedCode);

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTotpOnWhenTheCodeHas256Characters() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, "7".repeat(MAX_LENGTH));

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTotpOnWhenTheRecoveryCodeIsWrong() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD,
				TotpFixture.wrongRecoveryCode(judy.recoveryCodes()));

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTotpOnWhenALoginUsedTheRecoveryCode() {
		TotpUser judy = aUserWithTotpOn("judy");
		String usedCode = judy.recoveryCodes().getFirst();
		assertThat(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(judy), usedCode))
			.as("the login that uses the recovery code").hasStatusOk();
		UserDocument.Totp before = totpOf(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, usedCode);

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTheTotpDataOfBothUsersWhenTheRecoveryCodeIsOfAnotherUser() {
		TotpUser judy = aUserWithTotpOn("judy");
		TotpUser mallory = aUserWithTotpOn("mallory");
		UserDocument.Totp totpOfJudy = totpOf(judy);
		UserDocument.Totp totpOfMallory = totpOf(mallory);
		String codeOfMallory = mallory.recoveryCodes().getFirst();

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfMallory);

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, totpOfJudy);
		assertTotpStaysOn(mallory, totpOfMallory);
		assertThat(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(mallory), codeOfMallory))
			.as("the login of mallory with the own recovery code").hasStatusOk();
	}

	@Test
	void disableTurnsOffTotpWhenACorrectTotpCodeFollowsAWrongOne() {
		TotpUser judy = aUserWithTotpOn("judy");
		LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD,
				TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant())), HttpStatus.BAD_REQUEST,
				"invalid-credentials");

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy));

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(judy.username()).totp()).as("the TOTP data of the user document").isNull();
	}

	@Test
	void disableGivesTotpBlockedAndKeepsTotpOnWhenTheWrongTotpCodeReachesTheDefaultLimitOfFive() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, wrongCode),
					HttpStatus.BAD_REQUEST, "invalid-credentials");
		}

		MvcTestResult fifth = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, wrongCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesTotpBlockedWhenTheWrongCodesOfTotpLoginsAndOfDisablesTogetherReachTheLimit() {
		TotpUser judy = aUserWithTotpOn("judy");
		String wrongTotpCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		String totpChallenge = totpChallengeOfALogin(judy);
		for (int wrong = 1; wrong <= 2; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongTotpCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}
		LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, wrongTotpCode),
				HttpStatus.BAD_REQUEST, "invalid-credentials");
		LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD,
				TotpFixture.wrongRecoveryCode(judy.recoveryCodes())), HttpStatus.BAD_REQUEST, "invalid-credentials");

		MvcTestResult fifth = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD,
				TotpFixture.wrongRecoveryCode(judy.recoveryCodes()));

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTotpBlockedWhenTheWrongCodesOfDisablesCameBeforeAndTheWrongCodeReachesTheLimit() {
		TotpUser judy = aUserWithTotpOn("judy");
		String wrongTotpCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong <= 2; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, wrongTotpCode),
					HttpStatus.BAD_REQUEST, "invalid-credentials");
			LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD,
					TotpFixture.wrongRecoveryCode(judy.recoveryCodes())), HttpStatus.BAD_REQUEST,
					"invalid-credentials");
		}
		String totpChallenge = totpChallengeOfALogin(judy);
		long sessionsBefore = sessionsOf(judy);

		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallenge, wrongTotpCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertThat(sessionsOf(judy)).as("the sessions of the user").isEqualTo(sessionsBefore);
	}

	@Test
	void disableGivesTotpBlockedAndKeepsTotpOnWhenTheTotpCodeIsCorrectDuringTheBlock() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);
		startTheBlockWithDisables(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy));

		LoginRequests.assertProblem(disable, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableGivesInvalidCredentialsAndKeepsTotpOnWhenThePasswordIsWrongDuringTheBlock() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);
		startTheBlockWithDisables(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, judy.sessionJwt(), WRONG_PASSWORD, codeOfTheApp(judy));

		LoginRequests.assertProblem(disable, HttpStatus.BAD_REQUEST, "invalid-credentials");
		assertTotpStaysOn(judy, before);
	}

	@Test
	void disableTurnsOffTotpWithARecoveryCodeThatTheBlockRefusedWhenItComesAfterTheFifteenMinutes() {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);
		String recoveryCode = judy.recoveryCodes().getFirst();
		startTheBlockWithDisables(judy);
		LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, recoveryCode),
				HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertTotpStaysOn(judy, before);
		CLOCK.advance(TIME_OF_THE_BLOCK.plusSeconds(1));
		TotpUser refreshed = afterARefresh(judy);

		MvcTestResult disable = LoginRequests.totpDisable(mvc, refreshed.sessionJwt(), PASSWORD, recoveryCode);

		assertThat(disable).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storedUser(judy.username()).totp()).as("the TOTP data of the user document").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	@Test
	void disableGivesTotpBlockedOnlyAtTheFifthWrongCodeWhenTotpIsOnAgainAfterADisableThatFollowedFourWrongCodes() {
		TotpUser judy = aUserWithTotpOn("judy");
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, wrongCode),
					HttpStatus.BAD_REQUEST, "invalid-credentials");
		}
		assertThat(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy)))
			.as("the disable with the correct TOTP code after 4 wrong codes").hasStatus(HttpStatus.NO_CONTENT);
		String newSecret = LoginRequests.turnOnTotpAndKeepTheSecret(mvc, judy.sessionJwt(), CLOCK.instant());
		CLOCK.advance(TIME_STEP);
		String newWrongCode = TotpFixture.wrongCode(newSecret, CLOCK.instant());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, newWrongCode),
					HttpStatus.BAD_REQUEST, "invalid-credentials");
		}

		MvcTestResult fifth = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, newWrongCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void disableGivesTotpBlockedToACorrectTotpCodeAndKeepsTotpOnWhenFiveWrongCodesCameAtTheSameTime()
			throws Exception {
		TotpUser judy = aUserWithTotpOn("judy");
		UserDocument.Totp before = totpOf(judy);
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int round = 1; round <= BLOCK_ROUNDS; round++) {
				String sessionJwt = judy.sessionJwt();
				String wrongTotpCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
				var together = new CyclicBarrier(DEFAULT_LIMIT);
				List<Future<MvcTestResult>> attempts = new ArrayList<>();
				for (int wrong = 1; wrong <= DEFAULT_LIMIT; wrong++) {
					// Wrong TOTP codes and wrong recovery codes, so that both comparisons run at the same time.
					String wrongCode = wrong % 2 == 1 ? wrongTotpCode
							: TotpFixture.wrongRecoveryCode(judy.recoveryCodes());
					attempts.add(threads.submit(disableAtTheSameTime(together, sessionJwt, wrongCode)));
				}
				List<MvcTestResult> results = new ArrayList<>();
				for (Future<MvcTestResult> attempt : attempts) {
					results.add(attempt.get(30, TimeUnit.SECONDS));
				}

				// The 5 wrong codes count 1 after the other: the first 4 stay below the limit, and the fifth reaches it.
				assertThat(results.stream().map(result -> result.getResponse().getStatus()).toList())
					.as("round %d: the status codes of the 5 wrong codes", round)
					.containsExactlyInAnyOrder(400, 400, 400, 400, 429);
				for (MvcTestResult result : results) {
					boolean blocked = result.getResponse().getStatus() == HttpStatus.TOO_MANY_REQUESTS.value();
					LoginRequests.assertProblem(result, blocked ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_REQUEST,
							blocked ? "totp-blocked" : "invalid-credentials");
				}
				MvcTestResult correct = LoginRequests.totpDisable(mvc, sessionJwt, PASSWORD, codeOfTheApp(judy));
				LoginRequests.assertProblem(correct, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
				assertTotpStaysOn(judy, before);
				// The next round starts after the block, with the count at 0, a time step that no round used, and a new
				// session JWT, because a session JWT ends 15 minutes after its start.
				CLOCK.advance(TIME_OF_THE_BLOCK.plusSeconds(1));
				judy = afterARefresh(judy);
			}
		}
	}

	@Test
	void disableGivesTotpBlockedAtTheSecondWrongCodeWhenAnAdminSetsTheLimitToTwo() {
		TotpUser judy = aUserWithTotpOn("judy");
		setTheLimit(2);
		String wrongCode = TotpFixture.wrongCode(judy.totpSecret(), CLOCK.instant());
		LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, wrongCode),
				HttpStatus.BAD_REQUEST, "invalid-credentials");

		MvcTestResult second = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, wrongCode);
		MvcTestResult correct = LoginRequests.totpDisable(mvc, judy.sessionJwt(), PASSWORD, codeOfTheApp(judy));

		LoginRequests.assertProblem(second, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		LoginRequests.assertProblem(correct, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
		assertThat(totpOnOf(judy.sessionJwt())).as("TOTP of the user").isTrue();
	}

	@Test
	void disableGivesTotpOffWhenTheUserHasNoTotpData() {
		String sessionJwt = sessionJwtOfANewUser("judy");

		MvcTestResult disable = LoginRequests.totpDisable(mvc, sessionJwt, PASSWORD, "123456");

		LoginRequests.assertProblem(disable, HttpStatus.CONFLICT, "totp-off");
		assertThat(storedUser("judy").totp()).as("the TOTP data of the user document").isNull();
	}

	@Test
	void disableGivesTotpOffAndKeepsTheSetupWhenTheSetupIsNotConfirmed() {
		String sessionJwt = sessionJwtOfANewUser("judy");
		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwt);
		assertThat(setup).as("the TOTP setup").hasStatusOk();
		String totpSecret = LoginRequests.totpSecretOf(setup);
		SecretReference setupSecret = storedUser("judy").totp().secret();

		MvcTestResult disable = LoginRequests.totpDisable(mvc, sessionJwt, PASSWORD,
				TotpFixture.code(totpSecret, CLOCK.instant()));

		LoginRequests.assertProblem(disable, HttpStatus.CONFLICT, "totp-off");
		UserDocument.Totp totp = storedUser("judy").totp();
		assertThat(totp).as("the TOTP data of the user document").isNotNull();
		assertThat(totp.state()).isEqualTo(TotpState.SETUP);
		assertThat(totp.secret()).isEqualTo(setupSecret);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(setupSecret.id());
	}

	@Test
	void disableGivesStatus401WhenTheRequestHasNoToken() {
		MvcTestResult disable = mvc.post().uri(LoginRequests.TOTP_DISABLE_PATH).contentType(MediaType.APPLICATION_JSON)
			.content(LoginRequests.totpDisableBody(PASSWORD, "123456")).exchange();

		assertThat(disable).hasStatus(HttpStatus.UNAUTHORIZED).headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(disable).bodyText().isEmpty();
	}

	/**
	 * Stores a local OpenCelium user, logs it in, and turns on TOTP for it with the TOTP code of the time step of the
	 * clock. Then the clock goes 1 time step forward, so that the TOTP code of the time step of the clock is a code that
	 * core did not accept yet for the user. The session of the login before TOTP stays open.
	 */
	private TotpUser aUserWithTotpOn(String username) {
		UserDocument user = UserFixture.aUser(username, PASSWORD).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, PASSWORD);
		assertThat(login).as("the login of %s before TOTP is on", username).hasStatusOk();
		String sessionJwt = LoginRequests.sessionJwtOf(login);
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc, sessionJwt,
				CLOCK.instant());
		assertThat(totpData.recoveryCodes()).as("the recovery codes of %s", username).hasSize(RECOVERY_CODES);
		CLOCK.advance(TIME_STEP);
		return new TotpUser(user.id(), username, totpData.totpSecret(), totpData.recoveryCodes(), sessionJwt,
				LoginRequests.refreshTokenOf(login));
	}

	/** The session JWT of a login of a new local OpenCelium user without TOTP. */
	private String sessionJwtOfANewUser(String username) {
		UserFixture.aUser(username, PASSWORD).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, PASSWORD);
		assertThat(login).as("the login of %s", username).hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	/**
	 * The user with the 2 new tokens of a refresh of its open session, for a case that goes past the 15 minutes of a
	 * session JWT. A refresh needs no TOTP code.
	 */
	private TotpUser afterARefresh(TotpUser user) {
		MvcTestResult refresh = LoginRequests.refresh(mvc, user.refreshToken());
		assertThat(refresh).as("the refresh of the session of %s", user.username()).hasStatusOk();
		return new TotpUser(user.id(), user.username(), user.totpSecret(), user.recoveryCodes(),
				LoginRequests.sessionJwtOf(refresh), LoginRequests.refreshTokenOf(refresh));
	}

	/** The TOTP challenge of a login of the user with the correct password. */
	private String totpChallengeOfALogin(TotpUser user) {
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), PASSWORD);
		assertThat(login).as("the login of %s with the password", user.username()).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
	}

	/**
	 * Disables with the correct password and a wrong TOTP code up to the default limit: the first 4 get
	 * {@code invalid-credentials}, and the fifth starts the TOTP block of the user.
	 */
	private void startTheBlockWithDisables(TotpUser user) {
		String wrongCode = TotpFixture.wrongCode(user.totpSecret(), CLOCK.instant());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, user.sessionJwt(), PASSWORD, wrongCode),
					HttpStatus.BAD_REQUEST, "invalid-credentials");
		}
		LoginRequests.assertProblem(LoginRequests.totpDisable(mvc, user.sessionJwt(), PASSWORD, wrongCode),
				HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	/**
	 * A disable with the correct password that waits at the barrier, so that it starts together with the other
	 * disables of the barrier.
	 */
	private Callable<MvcTestResult> disableAtTheSameTime(CyclicBarrier together, String sessionJwt, String code) {
		return () -> {
			together.await(10, TimeUnit.SECONDS);
			return LoginRequests.totpDisable(mvc, sessionJwt, PASSWORD, code);
		};
	}

	/** The default admin changes the setting {@code totp.max-wrong-codes} through the settings API. */
	private void setTheLimit(int limit) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody("totp.max-wrong-codes", String.valueOf(limit)));
		assertThat(change).as("the change of the setting totp.max-wrong-codes to %d", limit).hasStatusOk();
	}

	/**
	 * TOTP of the user is on, with the TOTP secret and the recovery codes of the TOTP data that the case read before,
	 * and the tenant keeps the secret of each of them.
	 */
	private void assertTotpStaysOn(TotpUser user, UserDocument.Totp before) {
		assertThat(totpOnOf(user.sessionJwt())).as("TOTP of %s in the current user", user.username()).isTrue();
		UserDocument.Totp after = totpOf(user);
		assertThat(after.state()).as("the state of the TOTP data of %s", user.username())
			.isEqualTo(TotpState.ON);
		assertThat(after.secret()).as("the TOTP secret of %s", user.username()).isEqualTo(before.secret());
		assertThat(after.recoveryCodes()).as("the recovery codes of %s", user.username())
			.containsExactlyElementsOf(before.recoveryCodes());
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsAll(secretIdsOf(before));
	}

	/** The TOTP code that the authenticator app of the user shows at the time of the test clock. */
	private static String codeOfTheApp(TotpUser user) {
		return TotpFixture.code(user.totpSecret(), CLOCK.instant());
	}

	/** The field {@code totpOn} of the current user of the session JWT. */
	private boolean totpOnOf(String sessionJwt) {
		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);
		assertThat(me).as("the current user").hasStatusOk();
		return LoginRequests.totpOnOf(me);
	}

	private UserDocument storedUser(String username) {
		UserDocument user = mongo.findOne(query(where("username").is(username)), UserDocument.class);
		assertThat(user).as("the stored user %s", username).isNotNull();
		return user;
	}

	private UserDocument.Totp totpOf(TotpUser user) {
		UserDocument.Totp totp = storedUser(user.username()).totp();
		assertThat(totp).as("the TOTP data of the user %s", user.username()).isNotNull();
		return totp;
	}

	/** The IDs of the secrets of the TOTP data: the TOTP secret and each unused recovery code. */
	private static List<String> secretIdsOf(UserDocument.Totp totp) {
		List<String> ids = new ArrayList<>();
		ids.add(totp.secret().id());
		totp.recoveryCodes().forEach(reference -> ids.add(reference.id()));
		return ids;
	}

	private long sessionsOf(TotpUser user) {
		return mongo.getCollection(SESSIONS).countDocuments(new Document("userId", user.id()));
	}

	private List<String> tenantSecretIds() {
		return mongo.getCollection(TENANT_SECRETS).find().map(secret -> String.valueOf(secret.get("_id")))
			.into(new ArrayList<>());
	}

	/**
	 * A stored local OpenCelium user with TOTP on, and the 2 tokens of its open session.
	 *
	 * @param totpSecret    the Base32 text of the TOTP secret, from which the test calculates the TOTP codes
	 * @param recoveryCodes the 10 recovery codes of the confirm response
	 */
	private record TotpUser(String id, String username, String totpSecret, List<String> recoveryCodes,
			String sessionJwt, String refreshToken) {

	}

}
