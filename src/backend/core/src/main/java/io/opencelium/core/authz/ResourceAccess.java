package io.opencelium.core.authz;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;

/**
 * The access control of a resource with an ACL. The service of a feature reads the owner and the ACL entries of the
 * resource 1 time, gives them here with the access level that its operation needs, and holds no copy of the access
 * rule. Without an access level the resource does not exist for the OpenCelium user, so the feature gives the error
 * of an unknown key. An access level that is too low is refused here, and the access-denied handler writes the
 * response. The refusal of a request on 1 resource names no key.
 */
@Component
public final class ResourceAccess {

	ResourceAccess() {
	}

	/**
	 * @param userId the ID of the OpenCelium user who sends the request; the caller gives it, because the
	 *               authentication uses this feature
	 * @param rule   the owner and the ACL entries of the resource
	 * @param needed the access level that the operation needs
	 * @return the access level of the OpenCelium user, which contains the needed access level; nothing when the
	 *         OpenCelium user has no access to the resource
	 * @throws ResourceAccessDeniedException without a key when the access level of the OpenCelium user is below the
	 *                                       needed access level
	 */
	public Optional<AccessLevel> require(String userId, AccessRule rule, AccessLevel needed) {
		Optional<AccessLevel> level = rule.levelOf(userId);
		if (level.isPresent() && !level.get().contains(needed)) {
			throw new ResourceAccessDeniedException();
		}
		return level;
	}

	/**
	 * The access level of an OpenCelium user on a resource, without an operation that needs one, for example for the
	 * access level that a list shows for each resource.
	 *
	 * @param userId the ID of the OpenCelium user; the caller gives it, because the authentication uses this feature
	 * @param rule   the owner and the ACL entries of the resource
	 * @return the highest access level of the OpenCelium user on the resource; nothing when the OpenCelium user has no
	 *         access to the resource
	 */
	public Optional<AccessLevel> levelOf(String userId, AccessRule rule) {
		throw new UnsupportedOperationException();
	}

}
