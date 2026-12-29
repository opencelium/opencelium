package io.opencelium.core.auth;

import java.util.Objects;
import java.util.Set;

import org.springframework.security.core.AuthenticatedPrincipal;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantPrincipal;

/**
 * The roles are those of the session JWT: a change of the roles of the user applies only to the next session JWT. A
 * refresh token and a login code give no roles.
 */
public record UserPrincipal(String userId, TenantId tenantId, String sessionId, Set<String> roles)
		implements TenantPrincipal, AuthenticatedPrincipal {

	public UserPrincipal {
		Objects.requireNonNull(userId, "userId");
		Objects.requireNonNull(tenantId, "tenantId");
		Objects.requireNonNull(sessionId, "sessionId");
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	@Override
	public String getName() {
		return userId;
	}

}
