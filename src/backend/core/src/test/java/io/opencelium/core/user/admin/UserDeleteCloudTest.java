package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.util.Set;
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
 * In the cloud mode no OpenCelium user passes the permission rule "tenant admin", so each delete of an OpenCelium user
 * gets the problem {@code access-denied} with the status code 403, for a user ID and for {@code me} in the path, and for
 * each user of a tenant: without a role, with the role {@code MEMBER}, with the role {@code ADMIN}, and with the 2
 * roles. The session JWT comes from the fixture, because the cloud mode has no login of core.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class UserDeleteCloudTest {

	private static final TenantId TENANT = TenantId.of("tenant-a");

	private static final String ACCESS_DENIED = "access-denied";

	/** A text with the form of a user ID. */
	private static final String USER_ID = "0123456789abcdef01234567";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, UserDeleteCloudTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TokenSignature signature;

	/** A user of a tenant without a role, a member, an admin, and an admin that is also a member. */
	static Stream<Set<String>> rolesOfAUserOfATenant() {
		return Stream.of(Set.of(), Set.of(Roles.MEMBER), Set.of(Roles.ADMIN), Set.of(Roles.ADMIN, Roles.MEMBER));
	}

	@ParameterizedTest
	@MethodSource("rolesOfAUserOfATenant")
	void deleteGivesStatus403AccessDeniedWhenTheModeIsCloud(Set<String> roles) {
		String sessionJwt = SessionJwtFixture.sessionJwt(signature, TENANT, roles);

		MvcTestResult delete = UserRequests.delete(mvc, sessionJwt, USER_ID);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	@ParameterizedTest
	@MethodSource("rolesOfAUserOfATenant")
	void deleteGivesStatus403AccessDeniedWhenTheModeIsCloudAndThePathIsMe(Set<String> roles) {
		String sessionJwt = SessionJwtFixture.sessionJwt(signature, TENANT, roles);

		MvcTestResult delete = UserRequests.delete(mvc, sessionJwt, UserRequests.ME);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

}
