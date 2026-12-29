package io.opencelium.core.authz;

import java.util.Objects;
import java.util.Optional;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;

/**
 * The owner of a workflow at the turn of a run. A run uses the access levels of the owner on each connector and each
 * global variable, whoever starts it, so the state of the owner comes from the database and never from a login. Only the
 * access control makes this value, with {@link ResourceAccess#readRunOwner(String)}.
 */
public final class RunOwner {

	private final String userId;

	private final boolean locked;

	private final boolean tenantAdmin;

	RunOwner(String userId, boolean locked, boolean tenantAdmin) {
		this.userId = Objects.requireNonNull(userId, "userId");
		this.locked = locked;
		this.tenantAdmin = tenantAdmin;
	}

	/**
	 * @return {@code true} when a run of the workflows of this owner must fail: the owner is locked, a delete of the owner
	 *         is running or stopped, or the current tenant has no such OpenCelium user. Always {@code false} in the cloud
	 *         mode, where core does not know a lock.
	 */
	public boolean locked() {
		return locked;
	}

	/**
	 * In the self-host mode, the stored role {@code ADMIN} gives admin on each resource, also to a locked owner. In the
	 * cloud mode, no role gives an access level.
	 */
	public Optional<AccessLevel> levelOf(AccessRule rule) {
		return tenantAdmin ? Optional.of(AccessLevel.ADMIN) : rule.levelOf(userId);
	}

}
