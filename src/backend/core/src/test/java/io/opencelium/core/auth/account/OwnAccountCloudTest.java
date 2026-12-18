package io.opencelium.core.auth.account;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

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
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;

/**
 * In the cloud mode the Service Portal holds the password and the email of each OpenCelium user, so core changes
 * neither: the change of the own password and the change of the own email get the problem {@code not-local-user} with
 * the status code 409 for each user of a tenant, without a role, with the role {@code MEMBER} and with the role
 * {@code ADMIN}. The session JWT comes from the fixture, because the cloud mode has no login of core.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class OwnAccountCloudTest {

	private static final TenantId TENANT = TenantId.of("tenant-a");

	private static final String NOT_LOCAL_USER = "not-local-user";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, OwnAccountCloudTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TokenSignature signature;

	/** A user of a tenant without a role, a member of a tenant, and an admin of a tenant. */
	static Stream<Set<String>> rolesOfAUserOfATenant() {
		return Stream.of(Set.of(), Set.of(Roles.MEMBER), Set.of(Roles.ADMIN, Roles.MEMBER));
	}

	@ParameterizedTest
	@MethodSource("rolesOfAUserOfATenant")
	void changePasswordGivesStatus409NotLocalUserWhenTheModeIsCloud(Set<String> roles) {
		String sessionJwt = SessionJwtFixture.sessionJwt(signature, TENANT, roles);

		MvcTestResult change = UserRequests.changeOwnPassword(mvc, sessionJwt, newPassword(), newPassword());

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, NOT_LOCAL_USER);
	}

	@ParameterizedTest
	@MethodSource("rolesOfAUserOfATenant")
	void changeEmailGivesStatus409NotLocalUserWhenTheModeIsCloud(Set<String> roles) {
		String sessionJwt = SessionJwtFixture.sessionJwt(signature, TENANT, roles);

		MvcTestResult change = UserRequests.changeOwnEmail(mvc, sessionJwt, newPassword(),
				"mail-" + UUID.randomUUID() + "@example.com");

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, NOT_LOCAL_USER);
	}

	/** A password of 40 characters of 1 byte that follows the password rules. */
	private static String newPassword() {
		return "Pw-" + UUID.randomUUID();
	}

}
