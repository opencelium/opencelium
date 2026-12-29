package io.opencelium.core.auth.session;

import java.util.Objects;
import java.util.Set;

import io.opencelium.common.tenant.TenantId;

public record AuthenticatedUser(String userId, TenantId tenantId, Set<String> roles) {

	public AuthenticatedUser {
		Objects.requireNonNull(userId, "userId");
		Objects.requireNonNull(tenantId, "tenantId");
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

}
