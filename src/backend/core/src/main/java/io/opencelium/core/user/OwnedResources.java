package io.opencelium.core.user;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "owned-resources", propagate = false)
public interface OwnedResources {

	/**
	 * Must also remove each ACL entry for the deleted user from the resources of the tenant. A delete after one that
	 * stopped calls it again, also with another new owner. The new owner must not be able to send a kept secret to an
	 * address of its own.
	 */
	void move(String userId, String newOwnerId);

}
