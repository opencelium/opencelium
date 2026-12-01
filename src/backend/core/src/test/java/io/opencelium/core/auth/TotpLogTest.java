package io.opencelium.core.auth;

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
 * recovery codes. The case of the setup is the one of the hand test, 2 setups of the default admin. The case of the
 * confirmation turns on TOTP for a user that the case stores, so that the default admin of the other case keeps no
 * TOTP. The web layer of Spring writes the body of each request and of each response to the log at the level DEBUG,
 * so the cases run with that level, as an operator can set it: core then must write no body of a TOTP endpoint to the
 * log. A code is found in the log only as a whole number, with no digit right before it or right after it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpLogTest {

	private static final String WEB_LOGGER = "org.springframework.web";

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

}
