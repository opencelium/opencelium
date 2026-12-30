package io.opencelium.core.auth.session;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/// The mocks refuse no user, so only the form of the login decides.
class ActiveUserCheckTest {

	private static final UserPrincipal USER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	private final ActiveUserCheck check = new ActiveUserCheck(mock(TenantRunner.class), mock(ResourceAccess.class));

	@Test
	void authorizeRefusesALoginThatIsNotAuthenticated() {
		assertThat(isGranted(UsernamePasswordAuthenticationToken.unauthenticated(USER, null))).isFalse();
		assertThat(isGranted(UsernamePasswordAuthenticationToken.authenticated(USER, null, List.of()))).isTrue();
	}

	@Test
	void authorizeRefusesARequestWithoutALoginAndWithAnotherPrincipal() {
		assertThat(isGranted(null)).isFalse();
		assertThat(isGranted(new AnonymousAuthenticationToken("key", "anonymous",
				List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))))).isFalse();
	}

	private boolean isGranted(Authentication login) {
		return check.authorize(() -> login, null).isGranted();
	}

}
