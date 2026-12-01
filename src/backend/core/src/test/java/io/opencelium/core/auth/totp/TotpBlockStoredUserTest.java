package io.opencelium.core.auth.totp;

import java.nio.file.Path;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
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
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * An OpenCelium user whose TOTP data was stored before the TOTP block existed has no field of the TOTP block in its user
 * document. Such a user has the count 0 and no block: each wrong code counts from 0, the fifth wrong code at the default
 * limit starts the block, and a correct TOTP code or an unused recovery code gives a session.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpBlockStoredUserTest {

	private static final String USERS = "users";

	private static final String PASSWORD = "Stored-Password-1";

	/** The default of the setting {@code totp.max-wrong-codes}. */
	private static final int DEFAULT_LIMIT = 5;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpBlockStoredUserTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void totpLoginGivesTotpBlockedAtTheFifthWrongCodeWhenTheStoredUserHasNoTotpBlock() {
		LoginRequests.TotpData totpData = aStoredUserWithTotpOnAndNoTotpBlock("stella");
		String totpChallenge = totpChallengeOfALogin("stella");
		String wrongCode = TotpFixture.wrongCode(totpData.totpSecret(), Instant.now());
		for (int wrong = 1; wrong < DEFAULT_LIMIT; wrong++) {
			LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, wrongCode),
					HttpStatus.UNAUTHORIZED, "invalid-totp-code");
		}

		MvcTestResult fifth = LoginRequests.totpLogin(mvc, totpChallenge, wrongCode);

		LoginRequests.assertProblem(fifth, HttpStatus.TOO_MANY_REQUESTS, "totp-blocked");
	}

	@Test
	void totpLoginGivesTheTokensWhenTheStoredUserHasNoTotpBlockAndTheTotpCodeIsCorrect() {
		LoginRequests.TotpData totpData = aStoredUserWithTotpOnAndNoTotpBlock("tom");
		String correctCode = TotpFixture.codeOfTimeStep(TotpFixture.secretBytes(totpData.totpSecret()),
				TotpFixture.timeStep(Instant.now()) + 1);

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin("tom"), correctCode);

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	@Test
	void totpLoginGivesTheTokensWhenTheStoredUserHasNoTotpBlockAndTheRecoveryCodeIsUnused() {
		LoginRequests.TotpData totpData = aStoredUserWithTotpOnAndNoTotpBlock("ursula");

		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, totpChallengeOfALogin("ursula"),
				totpData.recoveryCodes().getFirst());

		assertThat(totpLogin).hasStatusOk();
		assertThat(LoginRequests.sessionJwtOf(totpLogin)).isNotBlank();
	}

	/** Turns on TOTP for a new user, then removes the TOTP block from its user document, as an older version stored it. */
	private LoginRequests.TotpData aStoredUserWithTotpOnAndNoTotpBlock(String username) {
		UserFixture.aUser(username, PASSWORD).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, PASSWORD);
		assertThat(login).as("the login of %s before TOTP is on", username).hasStatusOk();
		LoginRequests.TotpData totpData = LoginRequests.turnOnTotpAndKeepTheTotpData(mvc,
				LoginRequests.sessionJwtOf(login), Instant.now());
		mongo.updateFirst(query(where("username").is(username)), new Update().unset("totp.block"), USERS);
		return totpData;
	}

	/** The TOTP challenge of a login of the user with the correct password. */
	private String totpChallengeOfALogin(String username) {
		MvcTestResult login = LoginRequests.logIn(mvc, username, PASSWORD);
		assertThat(login).as("the login of %s with the password", username).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
	}

}
