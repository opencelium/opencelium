package io.opencelium.core.authz;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import io.opencelium.core.config.DeploymentMode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Only an OpenCelium user with the role {@code ADMIN} of a self-host installation passes the rule "tenant admin",
 * which gives the access level admin on each resource of the tenant. A login without a role, with another role, a
 * login that is not authenticated, and no login do not pass it. In the cloud mode nobody passes it, also an OpenCelium
 * user with the role {@code ADMIN}.
 */
class TenantAdminTest {

	private static final Authentication ADMIN = UsernamePasswordAuthenticationToken.authenticated("user-1", null,
			List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

	@Test
	void checkPassesWhenTheUserHasTheAdminRoleInTheSelfHostMode() {
		assertThat(new TenantAdmin(DeploymentMode.SELF_HOST).check(ADMIN)).isTrue();
	}

	@Test
	void checkRefusesWhenTheUserHasNoAdminRole() {
		Authentication withoutRole = UsernamePasswordAuthenticationToken.authenticated("user-2", null, List.of());
		Authentication otherRole = UsernamePasswordAuthenticationToken.authenticated("user-3", null,
				List.of(new SimpleGrantedAuthority("ROLE_EDITOR")));
		var rule = new TenantAdmin(DeploymentMode.SELF_HOST);

		assertThat(rule.check(withoutRole)).as("a login without a role").isFalse();
		assertThat(rule.check(otherRole)).as("a login with another role").isFalse();
	}

	@Test
	void checkRefusesWhenThereIsNoLogin() {
		assertThat(new TenantAdmin(DeploymentMode.SELF_HOST).check(null)).isFalse();
	}

	@Test
	void checkRefusesWhenTheLoginWithTheAdminRoleIsNotAuthenticated() {
		var notAuthenticated = new TestingAuthenticationToken("user-4", null, "ROLE_ADMIN");
		notAuthenticated.setAuthenticated(false);

		assertThat(new TenantAdmin(DeploymentMode.SELF_HOST).check(notAuthenticated)).isFalse();
	}

	@Test
	void checkRefusesWhenTheModeIsCloud() {
		assertThat(new TenantAdmin(DeploymentMode.CLOUD).check(ADMIN)).isFalse();
	}

}
