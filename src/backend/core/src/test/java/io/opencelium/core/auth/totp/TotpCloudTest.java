package io.opencelium.core.auth.totp;

import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In the cloud mode no OpenCelium user has TOTP: the Service Portal gives its own second factor. The start of a TOTP
 * setup gets the problem {@code totp-not-available} for each user of a tenant, also for an admin of the tenant, and the
 * response shows no TOTP secret. The end of a login with a TOTP challenge gets the same problem. The session JWT comes
 * from the fixture, because the cloud mode has no login of core.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpCloudTest {

	private static final TenantId TENANT = TenantId.of("tenant-a");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, TotpCloudTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TokenSignature signature;

	/** A user of a tenant without a role, and an admin of a tenant. */
	static Stream<Set<String>> rolesOfAUserOfATenant() {
		return Stream.of(Set.of(), Set.of(Roles.ADMIN));
	}

	@ParameterizedTest
	@MethodSource("rolesOfAUserOfATenant")
	void setupGivesTotpNotAvailableWhenTheModeIsCloud(Set<String> roles) {
		String sessionJwt = SessionJwtFixture.sessionJwt(signature, TENANT, roles);

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwt);

		LoginRequests.assertProblem(setup, HttpStatus.CONFLICT, "totp-not-available");
		assertThat(setup).bodyJson().doesNotHavePath("$.totpSecret").doesNotHavePath("$.otpauthUri");
	}

	@Test
	void totpLoginGivesTotpNotAvailableWhenTheModeIsCloud() {
		MvcTestResult totpLogin = LoginRequests.totpLogin(mvc, "a-totp-challenge", "123456");

		LoginRequests.assertProblem(totpLogin, HttpStatus.CONFLICT, "totp-not-available");
	}

}
