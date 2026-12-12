package io.opencelium.core.authz;

import java.util.Objects;
import java.util.Optional;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclForm.SubjectKind;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The access control of a resource with an ACL. The service of a feature reads the owner and the ACL entries of the
 * resource 1 time, gives them here with the access level that its operation needs, and holds no copy of the access
 * rule. Without an access level the resource does not exist for the OpenCelium user, so the feature gives the error
 * of an unknown key. An access level that is too low is refused here, and the access-denied handler writes the
 * response. The refusal of a request on 1 resource names no key.
 * <p>
 * The access rule has 2 forms here: the access level of 1 OpenCelium user on 1 resource, which {@link #levelOf} and
 * {@link #require} give from the owner and the ACL entries that a feature read, and {@link #accessCondition}, the
 * condition of a query that finds the resources with an access level for the OpenCelium user. A feature uses these and
 * holds no copy of the rule, so that a list never shows a resource that a read refuses.
 */
@Component
public final class ResourceAccess {

	private final TenantAdmin tenantAdmin;

	/**
	 * @param tenantAdmin the rule "tenant admin", which gives the OpenCelium user of the current request the access level
	 *                    admin on each resource of the tenant
	 */
	ResourceAccess(TenantAdmin tenantAdmin) {
		this.tenantAdmin = tenantAdmin;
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
		Optional<AccessLevel> level = levelOf(userId, rule);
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
		return rule.levelOf(userId);
	}

	/**
	 * The access rule as the condition of a query on the stored form of a resource, for a list of the resources that an
	 * OpenCelium user can use. It matches a resource when the OpenCelium user is its owner, when an ACL entry names
	 * that user, or when an ACL entry is for each OpenCelium user of the tenant. These are the resources for which
	 * {@link #levelOf} gives an access level. The condition has no tenant clause: the tenant-document access of the
	 * query adds it. It gives no access level, so a caller that needs one reads the owner and the ACL entries of each
	 * resource and asks {@link #levelOf}.
	 *
	 * @param userId the ID of the OpenCelium user; the caller gives it, because the authentication uses this feature
	 * @return the condition of the query
	 */
	public Criteria accessCondition(String userId) {
		Objects.requireNonNull(userId, "userId");
		return new Criteria().orOperator(where(StoredAclForm.OWNER).is(userId),
				where(StoredAclForm.ACL).elemMatch(where(StoredAclForm.KIND).is(SubjectKind.USER.stored())
					.and(StoredAclForm.USER_ID).is(userId)),
				where(StoredAclForm.ACL).elemMatch(where(StoredAclForm.KIND).is(SubjectKind.EVERYONE.stored())));
	}

	/**
	 * The condition of a query for the list of the resources of an OpenCelium user: the resources that the user owns,
	 * and each resource with an ACL entry for that user or for each OpenCelium user of the tenant. The rule "tenant
	 * admin" does not apply, so a tenant admin gets the same list as each other OpenCelium user. The condition has no
	 * tenant clause: the tenant-document access of the query adds it.
	 *
	 * @param userId the ID of the OpenCelium user; the caller gives it, because the authentication uses this feature
	 * @return the condition of the query
	 */
	public Criteria listCondition(String userId) {
		throw new UnsupportedOperationException();
	}

}
