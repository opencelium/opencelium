package io.opencelium.core.user;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The resources that an OpenCelium user owns in a feature above the users, for example the invokers and the
 * connectors, at the delete of that OpenCelium user. The user feature does not know these resources, so each feature
 * whose resources have an owner implements this contract on its own collection, and the delete of an OpenCelium user
 * calls each implementation before it deletes the user document. The name {@code user::owned-resources} opens only
 * this interface to such a feature.
 */
@NamedInterface(name = "owned-resources", propagate = false)
public interface OwnedResources {

	/**
	 * Gives each resource of the OpenCelium user to the new owner, and removes each ACL entry for the OpenCelium user
	 * from each resource of the current tenant. An ACL entry for each OpenCelium user of the tenant stays. A moved
	 * resource loses its ACL entry for the new owner, because the owner always has the access level admin. When the new
	 * owner has a resource with the name of a moved resource already, the moved resource gets the name with {@code _}
	 * and the lowest free number, and only a new name gives a new revision number. A second call with the same 2 user
	 * IDs completes a call that stopped. The call gives no field of a resource to the user feature.
	 *
	 * @param userId     the user ID of the OpenCelium user that the delete removes
	 * @param newOwnerId the user ID of the new owner, an OpenCelium user of the current tenant
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	void move(String userId, String newOwnerId);

}
