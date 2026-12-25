package io.opencelium.core.authz;

import java.util.Optional;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;

/**
 * The owner of a workflow at the start of a run. A run uses the access levels of the owner on each connector and each
 * global variable, whoever starts it, so the state of the owner comes from the database and never from the login of the
 * request. Only the access control makes this value, with {@link ResourceAccess#readRunOwner(String)}.
 */
public final class RunOwner {

	RunOwner() {
		throw new UnsupportedOperationException("The owner of a run is not implemented.");
	}

	/**
	 * @return {@code true} when a run of the workflows of this owner must fail: the owner is locked, a delete of the owner
	 *         is running or stopped, or the current tenant has no such OpenCelium user. Always {@code false} in the cloud
	 *         mode, where core does not know a lock.
	 */
	public boolean locked() {
		throw new UnsupportedOperationException("The lock state of the owner of a run is not implemented.");
	}

	/**
	 * The access level of the owner on 1 resource of the current tenant. In the self-host mode, the stored role
	 * {@code ADMIN} gives admin on each resource. In the cloud mode, no role gives an access level.
	 *
	 * @param rule the owner and the ACL entries of the resource
	 * @return the highest access level of the owner of the workflow on the resource; nothing without access
	 */
	public Optional<AccessLevel> levelOf(AccessRule rule) {
		throw new UnsupportedOperationException("The access level of the owner of a run is not implemented.");
	}

}
