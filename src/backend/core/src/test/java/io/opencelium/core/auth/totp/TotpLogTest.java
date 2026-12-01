package io.opencelium.core.auth.totp;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No log line shows a TOTP secret, in its Base32 text or in its otpauth URI: only the setup response shows them. No log
 * line shows a TOTP code of a confirmation, wrong or correct, or a recovery code: only the confirm response shows the
 * recovery codes. No log line shows a TOTP challenge, a TOTP code of a login with TOTP on, wrong or correct, or a token
 * of the session that the correct TOTP code starts. No log line shows a recovery code of a login, unused, used or
 * wrong, and no code that the TOTP block refuses. No log line shows a password, a TOTP code or a recovery code of a
 * request that turns off TOTP, wrong or correct, also when the TOTP block refuses it. The case of the setup is the one
 * of the hand test, 2 setups of the default admin. The cases of the confirmation, of the login and of the end of TOTP
 * turn on TOTP for a user that the case stores, so that the default admin of the other case keeps no TOTP. The web
 * layer of Spring writes the body of each request and of each response to the log at the level DEBUG, so the cases run
 * with that level, as an operator can set it: core then must write no body of a TOTP endpoint to the log. A code is
 * found in the log only as a whole number, with no digit right before it or right after it. The clock of the
 * application is the real clock.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpLogTest {

	private static final String WEB_LOGGER = "org.springframework.web";

	/** The default of the setting {@code totp.max-wrong-codes}. */
	private static final int DEFAULT_LIMIT = 5;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void setupShowsNoTotpSecretInTheLogWhenTheDefaultAdminStartsTwoSetupsWithTheWebLogAtDebug(CapturedOutput output) {
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		LogLevel webLevel = logging.getLoggerConfiguration(WEB_LOGGER).getConfiguredLevel();
		List<String> shown = new ArrayList<>();
		logging.setLogLevel(WEB_LOGGER, LogLevel.DEBUG);
		try {
			assertThat(logging.getLoggerConfiguration(WEB_LOGGER).getEffectiveLevel()).as("the level of the web log")
				.isEqualTo(LogLevel.DEBUG);
			String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
			for (int setupNumber = 1; setupNumber <= 2; setupNumber++) {
				MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwt);
				assertThat(setup).as("the setup %d", setupNumber).hasStatusOk();
				shown.add(LoginRequests.totpSecretOf(setup).replace("=", ""));
				shown.add(LoginRequests.otpauthUriOf(setup));
			}
		}
		finally {
			logging.setLogLevel(WEB_LOGGER, webLevel);
		}
		assertThat(output.getAll()).as("the log").doesNotContain(shown);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void confirmShowsNoTotpCodeAndNoRecoveryCodeInTheLogWhenAUserConfirmsTheSetupWithTheWebLogAtDebug(
			CapturedOutput output) {
		UserFixture.aUser("judy", "Judy-Password-1").storeIn(tenantRunner, documents);
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		LogLevel webLevel = logging.getLoggerConfiguration(WEB_LOGGER).getConfiguredLevel();
		List<String> shown = new ArrayList<>();
		logging.setLogLevel(WEB_LOGGER, LogLevel.DEBUG);
		try {
			assertThat(logging.getLoggerConfiguration(WEB_LOGGER).getEffectiveLevel()).as("the level of the web log")
				.isEqualTo(LogLevel.DEBUG);
			MvcTestResult login = LoginRequests.logIn(mvc, "judy", "Judy-Password-1");
			assertThat(login).as("the login").hasStatusOk();
			String sessionJwt = LoginRequests.sessionJwtOf(login);
			MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwt);
			assertThat(setup).as("the setup").hasStatusOk();
			String totpSecret = LoginRequests.totpSecretOf(setup);
			String wrongCode = TotpFixture.wrongCode(totpSecret, Instant.now());
			MvcTestResult wrong = LoginRequests.totpConfirm(mvc, sessionJwt, wrongCode);
			assertThat(wrong).as("the confirmation with a wrong TOTP code").hasStatus(HttpStatus.BAD_REQUEST);
			shown.add(wrongCode);
			String correctCode = TotpFixture.code(totpSecret, Instant.now());
			MvcTestResult confirm = LoginRequests.totpConfirm(mvc, sessionJwt, correctCode);
			assertThat(confirm).as("the confirmation with the correct TOTP code").hasStatusOk();
			shown.add(correctCode);
			shown.addAll(LoginRequests.recoveryCodesOf(confirm));
		}
		finally {
			logging.setLogLevel(WEB_LOGGER, webLevel);
		}
		String log = output.getAll();
		assertThat(shown).as("the codes in the log")
			.noneSatisfy(code -> assertThat(log).containsPattern(TotpFixture.asAWholeNumber(code)));
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void totpLoginShowsNoTotpChallengeNoTotpCodeAndNoTokenInTheLogWhenAUserLogsInWithTheWebLogAtDebug(
			CapturedOutput output) {
		UserFixture.aUser("kim", "Kim-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult firstLogin = LoginRequests.logIn(mvc, "kim", "Kim-Password-1");
		assertThat(firstLogin).as("the login before TOTP is on").hasStatusOk();
		String totpSecret = LoginRequests.turnOnTotpAndKeepTheSecret(mvc, LoginRequests.sessionJwtOf(firstLogin),
				Instant.now());
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		LogLevel webLevel = logging.getLoggerConfiguration(WEB_LOGGER).getConfiguredLevel();
		List<String> codes = new ArrayList<>();
		List<String> values = new ArrayList<>();
		logging.setLogLevel(WEB_LOGGER, LogLevel.DEBUG);
		try {
			assertThat(logging.getLoggerConfiguration(WEB_LOGGER).getEffectiveLevel()).as("the level of the web log")
				.isEqualTo(LogLevel.DEBUG);
			MvcTestResult login = LoginRequests.logIn(mvc, "kim", "Kim-Password-1");
			assertThat(login).as("the login with the password").hasStatusOk();
			String totpChallenge = LoginRequests.totpChallengeOf(login);
			values.add(totpChallenge);
			String wrongCode = TotpFixture.wrongCode(totpSecret, Instant.now());
			MvcTestResult wrong = LoginRequests.totpLogin(mvc, totpChallenge, wrongCode);
			assertThat(wrong).as("the TOTP login with a wrong TOTP code").hasStatus(HttpStatus.UNAUTHORIZED);
			codes.add(wrongCode);
			// The confirmation used the TOTP code of the time step of its instant; the code of the step after it is new.
			String correctCode = TotpFixture.codeOfTimeStep(TotpFixture.secretBytes(totpSecret),
					TotpFixture.timeStep(Instant.now()) + 1);
			MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, correctCode);
			assertThat(totpLogin).as("the TOTP login with the correct TOTP code").hasStatusOk();
			codes.add(correctCode);
			values.add(LoginRequests.sessionJwtOf(totpLogin));
			values.add(LoginRequests.refreshTokenOf(totpLogin));
		}
		finally {
			logging.setLogLevel(WEB_LOGGER, webLevel);
		}
		String log = output.getAll();
		assertThat(codes).as("the TOTP codes in the log")
			.noneSatisfy(code -> assertThat(log).containsPattern(TotpFixture.asAWholeNumber(code)));
		assertThat(log).as("the log").doesNotContain(values);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void totpLoginShowsNoRecoveryCodeNoTotpChallengeAndNoTokenInTheLogWhenARecoveryCodeEndsTheLoginWithTheWebLogAtDebug(
			CapturedOutput output) {
		UserFixture.aUser("lee", "Lee-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult firstLogin = LoginRequests.logIn(mvc, "lee", "Lee-Password-1");
		assertThat(firstLogin).as("the login before TOTP is on").hasStatusOk();
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc,
				LoginRequests.sessionJwtOf(firstLogin), Instant.now());
		List<String> codes = new ArrayList<>(totpData.recoveryCodes());
		List<String> values = new ArrayList<>();
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		LogLevel webLevel = logging.getLoggerConfiguration(WEB_LOGGER).getConfiguredLevel();
		logging.setLogLevel(WEB_LOGGER, LogLevel.DEBUG);
		try {
			assertThat(logging.getLoggerConfiguration(WEB_LOGGER).getEffectiveLevel()).as("the level of the web log")
				.isEqualTo(LogLevel.DEBUG);
			String recoveryCode = totpData.recoveryCodes().getFirst();
			MvcTestResult login = LoginRequests.logIn(mvc, "lee", "Lee-Password-1");
			assertThat(login).as("the login with the password").hasStatusOk();
			String totpChallenge = LoginRequests.totpChallengeOf(login);
			values.add(totpChallenge);
			MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallenge, recoveryCode);
			assertThat(totpLogin).as("the login with an unused recovery code").hasStatusOk();
			values.add(LoginRequests.sessionJwtOf(totpLogin));
			values.add(LoginRequests.refreshTokenOf(totpLogin));
			MvcTestResult secondLogin = LoginRequests.logIn(mvc, "lee", "Lee-Password-1");
			assertThat(secondLogin).as("the second login with the password").hasStatusOk();
			String secondChallenge = LoginRequests.totpChallengeOf(secondLogin);
			values.add(secondChallenge);
			MvcTestResult used = LoginRequests.totpLogin(mvc, secondChallenge, recoveryCode);
			assertThat(used).as("the login with the used recovery code").hasStatus(HttpStatus.UNAUTHORIZED);
			String wrongCode = TotpFixture.wrongRecoveryCode(totpData.recoveryCodes());
			MvcTestResult wrong = LoginRequests.totpLogin(mvc, secondChallenge, wrongCode);
			assertThat(wrong).as("the login with a wrong recovery code").hasStatus(HttpStatus.UNAUTHORIZED);
			codes.add(wrongCode);
		}
		finally {
			logging.setLogLevel(WEB_LOGGER, webLevel);
		}
		String log = output.getAll();
		assertThat(codes).as("the recovery codes in the log")
			.noneSatisfy(code -> assertThat(log).containsPattern(TotpFixture.asAWholeNumber(code)));
		assertThat(log).as("the log").doesNotContain(values);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void totpLoginShowsNoCodeAndNoTotpChallengeInTheLogWhenTheTotpBlockRefusesTheCodesWithTheWebLogAtDebug(
			CapturedOutput output) {
		UserFixture.aUser("max", "Max-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult firstLogin = LoginRequests.logIn(mvc, "max", "Max-Password-1");
		assertThat(firstLogin).as("the login before TOTP is on").hasStatusOk();
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc,
				LoginRequests.sessionJwtOf(firstLogin), Instant.now());
		List<String> codes = new ArrayList<>(totpData.recoveryCodes());
		List<String> values = new ArrayList<>();
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		LogLevel webLevel = logging.getLoggerConfiguration(WEB_LOGGER).getConfiguredLevel();
		logging.setLogLevel(WEB_LOGGER, LogLevel.DEBUG);
		try {
			assertThat(logging.getLoggerConfiguration(WEB_LOGGER).getEffectiveLevel()).as("the level of the web log")
				.isEqualTo(LogLevel.DEBUG);
			MvcTestResult login = LoginRequests.logIn(mvc, "max", "Max-Password-1");
			assertThat(login).as("the login with the password").hasStatusOk();
			String totpChallenge = LoginRequests.totpChallengeOf(login);
			values.add(totpChallenge);
			String wrongCode = TotpFixture.wrongCode(totpData.totpSecret(), Instant.now());
			codes.add(wrongCode);
			for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
				assertThat(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode))
					.as("the login with the wrong TOTP code %d", wrong).hasStatus(HttpStatus.UNAUTHORIZED);
			}
			assertThat(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode))
				.as("the login with the wrong TOTP code that reaches the limit")
				.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
			// The confirmation used the TOTP code of the time step of its instant; the code of the step after it is new.
			String correctCode = TotpFixture.codeOfTimeStep(TotpFixture.secretBytes(totpData.totpSecret()),
					TotpFixture.timeStep(Instant.now()) + 1);
			codes.add(correctCode);
			assertThat(LoginRequests.totpLogin(mvc, totpChallenge, correctCode))
				.as("the login with the correct TOTP code during the block").hasStatus(HttpStatus.TOO_MANY_REQUESTS);
			assertThat(LoginRequests.totpLogin(mvc, totpChallenge, totpData.recoveryCodes().getFirst()))
				.as("the login with an unused recovery code during the block")
				.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		}
		finally {
			logging.setLogLevel(WEB_LOGGER, webLevel);
		}
		String log = output.getAll();
		assertThat(codes).as("the codes in the log")
			.noneSatisfy(code -> assertThat(log).containsPattern(TotpFixture.asAWholeNumber(code)));
		assertThat(log).as("the log").doesNotContain(values);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void disableShowsNoPasswordAndNoTotpCodeInTheLogWhenAUserTurnsOffTotpWithATotpCodeWithTheWebLogAtDebug(
			CapturedOutput output) {
		UserFixture.aUser("nia", "Nia-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult firstLogin = LoginRequests.logIn(mvc, "nia", "Nia-Password-1");
		assertThat(firstLogin).as("the login before TOTP is on").hasStatusOk();
		String sessionJwt = LoginRequests.sessionJwtOf(firstLogin);
		String totpSecret = LoginRequests.turnOnTotpAndKeepTheSecret(mvc, sessionJwt, Instant.now());
		List<String> codes = new ArrayList<>();
		List<String> passwords = List.of("Nia-Password-1", "Nia-Wrong-Password-1");
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		LogLevel webLevel = logging.getLoggerConfiguration(WEB_LOGGER).getConfiguredLevel();
		logging.setLogLevel(WEB_LOGGER, LogLevel.DEBUG);
		try {
			assertThat(logging.getLoggerConfiguration(WEB_LOGGER).getEffectiveLevel()).as("the level of the web log")
				.isEqualTo(LogLevel.DEBUG);
			// The confirmation used the TOTP code of the time step of its instant; the code of the step after it is new.
			String correctCode = TotpFixture.codeOfTimeStep(TotpFixture.secretBytes(totpSecret),
					TotpFixture.timeStep(Instant.now()) + 1);
			codes.add(correctCode);
			MvcTestResult wrongPassword = LoginRequests.totpDisable(mvc, sessionJwt, "Nia-Wrong-Password-1",
					correctCode);
			assertThat(wrongPassword).as("the disable with a wrong password").hasStatus(HttpStatus.BAD_REQUEST);
			String wrongCode = TotpFixture.wrongCode(totpSecret, Instant.now());
			codes.add(wrongCode);
			MvcTestResult wrong = LoginRequests.totpDisable(mvc, sessionJwt, "Nia-Password-1", wrongCode);
			assertThat(wrong).as("the disable with a wrong TOTP code").hasStatus(HttpStatus.BAD_REQUEST);
			MvcTestResult disable = LoginRequests.totpDisable(mvc, sessionJwt, "Nia-Password-1", correctCode);
			assertThat(disable).as("the disable with the correct TOTP code").hasStatus(HttpStatus.NO_CONTENT);
		}
		finally {
			logging.setLogLevel(WEB_LOGGER, webLevel);
		}
		String log = output.getAll();
		assertThat(codes).as("the TOTP codes in the log")
			.noneSatisfy(code -> assertThat(log).containsPattern(TotpFixture.asAWholeNumber(code)));
		assertThat(log).as("the log").doesNotContain(passwords);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void disableShowsNoPasswordAndNoRecoveryCodeInTheLogWhenAUserTurnsOffTotpWithARecoveryCodeWithTheWebLogAtDebug(
			CapturedOutput output) {
		UserFixture.aUser("omar", "Omar-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult firstLogin = LoginRequests.logIn(mvc, "omar", "Omar-Password-1");
		assertThat(firstLogin).as("the login before TOTP is on").hasStatusOk();
		String sessionJwt = LoginRequests.sessionJwtOf(firstLogin);
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc, sessionJwt, Instant.now());
		List<String> codes = new ArrayList<>(totpData.recoveryCodes());
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		LogLevel webLevel = logging.getLoggerConfiguration(WEB_LOGGER).getConfiguredLevel();
		logging.setLogLevel(WEB_LOGGER, LogLevel.DEBUG);
		try {
			assertThat(logging.getLoggerConfiguration(WEB_LOGGER).getEffectiveLevel()).as("the level of the web log")
				.isEqualTo(LogLevel.DEBUG);
			String wrongCode = TotpFixture.wrongRecoveryCode(totpData.recoveryCodes());
			codes.add(wrongCode);
			MvcTestResult wrong = LoginRequests.totpDisable(mvc, sessionJwt, "Omar-Password-1", wrongCode);
			assertThat(wrong).as("the disable with a wrong recovery code").hasStatus(HttpStatus.BAD_REQUEST);
			MvcTestResult disable = LoginRequests.totpDisable(mvc, sessionJwt, "Omar-Password-1",
					totpData.recoveryCodes().getFirst());
			assertThat(disable).as("the disable with an unused recovery code").hasStatus(HttpStatus.NO_CONTENT);
		}
		finally {
			logging.setLogLevel(WEB_LOGGER, webLevel);
		}
		String log = output.getAll();
		assertThat(codes).as("the recovery codes in the log")
			.noneSatisfy(code -> assertThat(log).containsPattern(TotpFixture.asAWholeNumber(code)));
		assertThat(log).as("the log").doesNotContain("Omar-Password-1");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void disableShowsNoCodeAndNoPasswordInTheLogWhenTheTotpBlockRefusesTheCodesWithTheWebLogAtDebug(
			CapturedOutput output) {
		UserFixture.aUser("pia", "Pia-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult firstLogin = LoginRequests.logIn(mvc, "pia", "Pia-Password-1");
		assertThat(firstLogin).as("the login before TOTP is on").hasStatusOk();
		String sessionJwt = LoginRequests.sessionJwtOf(firstLogin);
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc, sessionJwt, Instant.now());
		List<String> codes = new ArrayList<>(totpData.recoveryCodes());
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		LogLevel webLevel = logging.getLoggerConfiguration(WEB_LOGGER).getConfiguredLevel();
		logging.setLogLevel(WEB_LOGGER, LogLevel.DEBUG);
		try {
			assertThat(logging.getLoggerConfiguration(WEB_LOGGER).getEffectiveLevel()).as("the level of the web log")
				.isEqualTo(LogLevel.DEBUG);
			String wrongCode = TotpFixture.wrongCode(totpData.totpSecret(), Instant.now());
			codes.add(wrongCode);
			for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
				assertThat(LoginRequests.totpDisable(mvc, sessionJwt, "Pia-Password-1", wrongCode))
					.as("the disable with the wrong TOTP code %d", wrong).hasStatus(HttpStatus.BAD_REQUEST);
			}
			assertThat(LoginRequests.totpDisable(mvc, sessionJwt, "Pia-Password-1", wrongCode))
				.as("the disable with the wrong TOTP code that reaches the limit")
				.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
			// The confirmation used the TOTP code of the time step of its instant; the code of the step after it is new.
			String correctCode = TotpFixture.codeOfTimeStep(TotpFixture.secretBytes(totpData.totpSecret()),
					TotpFixture.timeStep(Instant.now()) + 1);
			codes.add(correctCode);
			assertThat(LoginRequests.totpDisable(mvc, sessionJwt, "Pia-Password-1", correctCode))
				.as("the disable with the correct TOTP code during the block").hasStatus(HttpStatus.TOO_MANY_REQUESTS);
			assertThat(LoginRequests.totpDisable(mvc, sessionJwt, "Pia-Password-1", totpData.recoveryCodes().getFirst()))
				.as("the disable with an unused recovery code during the block")
				.hasStatus(HttpStatus.TOO_MANY_REQUESTS);
		}
		finally {
			logging.setLogLevel(WEB_LOGGER, webLevel);
		}
		String log = output.getAll();
		assertThat(codes).as("the codes in the log")
			.noneSatisfy(code -> assertThat(log).containsPattern(TotpFixture.asAWholeNumber(code)));
		assertThat(log).as("the log").doesNotContain("Pia-Password-1");
	}

}
