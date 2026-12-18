package io.opencelium.core.authz;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user with the role {@code MEMBER}, the role {@code ADMIN} or both passes the rule "member", which
 * permits the make of an invoker or a connector. A login without a role, with another role, a login that is not
 * authenticated, and no login do not pass it. The rule has no deployment mode: it gives the same result in the
 * self-host mode and in the cloud mode.
 */
class MemberTest {

	private final Member rule = new Member();

	@Test
	void checkPassesWhenTheUserHasTheMemberRole() {
		assertThat(rule.check(withAuthorities("ROLE_MEMBER"))).isTrue();
	}

	@Test
	void checkPassesWhenTheUserHasTheAdminRole() {
		assertThat(rule.check(withAuthorities("ROLE_ADMIN"))).isTrue();
	}

	@Test
	void checkPassesWhenTheUserHasTheAdminRoleAndTheMemberRole() {
		assertThat(rule.check(withAuthorities("ROLE_ADMIN", "ROLE_MEMBER"))).isTrue();
	}

	@Test
	void checkRefusesWhenTheUserHasNoRole() {
		assertThat(rule.check(withAuthorities())).isFalse();
	}

	@Test
	void checkRefusesWhenTheUserHasOnlyAnotherRole() {
		assertThat(rule.check(withAuthorities("ROLE_EDITOR"))).isFalse();
	}

	@Test
	void checkRefusesWhenThereIsNoLogin() {
		assertThat(rule.check(null)).isFalse();
	}

	@Test
	void checkRefusesWhenTheLoginWithTheMemberRoleIsNotAuthenticated() {
		var notAuthenticated = new TestingAuthenticationToken("user-5", null, "ROLE_MEMBER");
		notAuthenticated.setAuthenticated(false);

		assertThat(rule.check(notAuthenticated)).isFalse();
	}

	/** An authenticated login with the authorities, as the authentication gives the roles of a session JWT. */
	private static Authentication withAuthorities(String... authorities) {
		return UsernamePasswordAuthenticationToken.authenticated("user-1", null,
				Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
	}

}
