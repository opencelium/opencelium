package io.opencelium.core.authz;

import java.util.Objects;
import java.util.Optional;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;

public final class RunOwner {

	private final String userId;

	private final boolean locked;

	private final boolean tenantAdmin;

	RunOwner(String userId, boolean locked, boolean tenantAdmin) {
		this.userId = Objects.requireNonNull(userId, "userId");
		this.locked = locked;
		this.tenantAdmin = tenantAdmin;
	}

	/** Also {@code true} for a deleted owner. Always {@code false} in the cloud mode, where core knows no lock. */
	public boolean locked() {
		return locked;
	}

	public Optional<AccessLevel> levelOf(AccessRule rule) {
		return tenantAdmin ? Optional.of(AccessLevel.ADMIN) : rule.levelOf(userId);
	}

}
