package io.opencelium.core.auth;

import java.nio.file.Path;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No log line shows a TOTP secret, in its Base32 text or in its otpauth URI: only the setup response shows them. The
 * case is the setup of the hand test, 2 setups of the default admin. The web layer of Spring writes the body of each
 * response to the log at the level DEBUG, so the case runs with that level, as an operator can set it: core then must
 * write no body of a TOTP endpoint to the log.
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

}
