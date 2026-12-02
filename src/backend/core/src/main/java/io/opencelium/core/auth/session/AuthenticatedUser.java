package io.opencelium.core.auth.session;

import java.util.Objects;
import java.util.Set;

import io.opencelium.common.tenant.TenantId;

/**
 * The OpenCelium user that a login authenticated, as the session service starts a session for it. Each login gives
 * this value after its own checks, so the session service knows no login strategy and no stored user. It holds no
 * password hash and no other state of the login.
 *
 * @param userId   the ID of the OpenCelium user
 * @param tenantId the tenant of the OpenCelium user
 * @param roles    the roles of the OpenCelium user at the login, for the first session JWT of the session
 */
public record AuthenticatedUser(String userId, TenantId tenantId, Set<String> roles) {

	public AuthenticatedUser {
		Objects.requireNonNull(userId, "userId");
		Objects.requireNonNull(tenantId, "tenantId");
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

}
