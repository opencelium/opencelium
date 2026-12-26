package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclForm.SubjectKind;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The access control of a resource with an ACL, and of a resource that only its own OpenCelium user changes
 * ({@link #requireSelf}, and {@link #requireStoredSender} for a sender that was deleted after its login). The service of
 * a feature reads the owner and the ACL entries of the resource 1 time, gives them here with the access level that its
 * operation needs, and holds no copy of the access rule. Without an access level the resource does not exist for the
 * OpenCelium user, so the feature gives the error of an unknown key. An access level that is too low is refused here,
 * and the access-denied handler writes the response. The refusal of a request on 1 resource names no key.
 * <p>
 * The access rule has 2 forms here: the access level of 1 OpenCelium user on 1 resource, which {@link #levelOf} and
 * {@link #require} give from the owner and the ACL entries that a feature read, and the condition of a query that
 * finds the resources with an access level for the OpenCelium user, which {@link #accessCondition} gives. A feature
 * uses these and holds no copy of the rule, so that a list never shows a resource that a read refuses. A conditional
 * write carries the condition with the access level of its operation, so that an ACL entry that another write lowers
 * after the examination gives no write.
 * <p>
 * The rule "tenant admin" adds the access level admin on each resource of the tenant to the access level from the
 * owner and the ACL entries, in both forms. It applies to the OpenCelium user of the current request only: the login
 * of the request, from the security context of Spring Security, must pass the rule {@link TenantAdmin}, and the name of
 * the login must be the user ID that the caller gives. For the access level of any other OpenCelium user, and without
 * a login, the access rule is the owner and the ACL entries only. The condition {@link #listCondition} leaves the rule
 * out, for the list of the resources that an OpenCelium user owns or that are shared with the user. For a run, the
 * login of the request has no effect: the run uses the access levels of the owner of the workflow, and
 * {@link #readRunOwner} takes the role of the owner from the database. {@link #isSenderLocked} takes the lock state of the
 * sender from there too.
 * <p>
 * Only an operation on the ACL entries needs the access level admin, and an ACL entry stays after the session JWT of its
 * sender expires. Thus, for an operation that needs admin, the rule "tenant admin" also reads the stored sender
 * ({@link StoredTenantAdmin}): a sender that is locked or that has no role {@code ADMIN} in the database has only the
 * access level from the owner and the ACL entries, and a sender that the database does not hold any more is refused. An
 * operation that needs a lower access level accepts the roles of the session JWT until it expires, but a feature whose
 * change stays after that, or that starts a run with the access levels of the owner, also asks
 * {@link #requireConfirmedSender(String, AccessRule)}.
 */
@Component
public final class ResourceAccess {

	private final TenantAdmin tenantAdmin;

	private final StoredTenantAdmin storedTenantAdmin;

	private final DeploymentMode deploymentMode;

	private final StoredSenders senders;

	/**
	 * @param tenantAdmin       the rule "tenant admin", which gives the OpenCelium user of the current request the
	 *                          access level admin on each resource of the tenant
	 * @param storedTenantAdmin the rule "tenant admin" with the stored sender, for an operation that needs the access
	 *                          level admin
	 * @param properties        the deployment mode of the installation
	 * @param senders           the stored senders of the current tenant, which hold no deleted OpenCelium user
	 */
	ResourceAccess(TenantAdmin tenantAdmin, StoredTenantAdmin storedTenantAdmin, OpenCeliumProperties properties,
			StoredSenders senders) {
		this.tenantAdmin = tenantAdmin;
		this.storedTenantAdmin = storedTenantAdmin;
		this.deploymentMode = properties.deploymentMode();
		this.senders = senders;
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
	 * @throws UnknownSenderException        when the operation needs the access level admin, the mode is self-host, and
	 *                                       the current tenant has no OpenCelium user with the user ID of the login any
	 *                                       more; the security filter chain answers it as a request without a valid
	 *                                       token
	 */
	public Optional<AccessLevel> require(String userId, AccessRule rule, AccessLevel needed) {
		Optional<AccessLevel> level = passesTenantAdmin(userId, needed) ? Optional.of(AccessLevel.ADMIN)
				: rule.levelOf(userId);
		if (level.isPresent() && !level.get().contains(needed)) {
			throw new ResourceAccessDeniedException();
		}
		return level;
	}

	/**
	 * The rule of a resource that belongs to 1 OpenCelium user and that only that OpenCelium user changes, for example
	 * the icon of an OpenCelium user. The rule "tenant admin" does not apply: an admin of the tenant does not change
	 * such a resource of another OpenCelium user.
	 *
	 * @param userId        the ID of the OpenCelium user who sends the request; the caller gives it, because the
	 *                      authentication uses this feature
	 * @param subjectUserId the ID of the OpenCelium user whom the resource belongs to
	 * @throws ResourceAccessDeniedException without a key when the 2 IDs are not the ID of the same OpenCelium user
	 */
	public void requireSelf(String userId, String subjectUserId) {
		if (userId == null || !userId.equals(subjectUserId)) {
			throw new ResourceAccessDeniedException();
		}
	}

	/**
	 * Refuses a deleted sender at a request that keeps data for the sender, for example the change of the icon of an
	 * OpenCelium user or the change of a workflow by its owner, and at a request for the ACL entries of a resource, before
	 * the feature looks for the key: a session JWT stays valid after the delete of its OpenCelium user. The stored lock
	 * state and the stored roles of the sender have no effect. In the cloud mode core deletes no OpenCelium user, so it
	 * reads no stored sender, and each sender passes.
	 *
	 * @param userId the ID of the OpenCelium user who sends the request; the caller gives it, because the
	 *               authentication uses this feature
	 * @throws UnknownSenderException when the mode is self-host and the current tenant has no OpenCelium user with this
	 *                                user ID any more, the same as for the rule "member"; the security filter chain
	 *                                answers it as a request without a valid token
	 */
	public void requireStoredSender(String userId) {
		if (deploymentMode == DeploymentMode.SELF_HOST && senders.find(userId).isEmpty()) {
			throw new UnknownSenderException();
		}
	}

	/**
	 * Refuses a sender that the database does not confirm, for an operation on 1 resource that has an effect after the
	 * session JWT of the sender expires or that uses the access levels of the owner: a change of a workflow, because each
	 * later run uses the change with the access levels of the owner, and the start of a workflow. For a change, the feature
	 * asks here at its first check and again directly before its write, because the body of a request can arrive slowly.
	 * <p>
	 * The access level of the owner does not come from a role, so a lock and a removed role do not refuse the owner here,
	 * but a deleted owner is refused as {@link #requireStoredSender} says. Each other sender that passes the rule "tenant
	 * admin" with its session JWT must also pass it with the stored sender, whatever access level the ACL entries give. In
	 * the cloud mode, core reads no stored sender, and each sender passes.
	 *
	 * @param userId the ID of the OpenCelium user who sends the request; the caller gives it, because the
	 *               authentication uses this feature
	 * @param rule   the owner and the ACL entries of the resource
	 * @throws UnknownSenderException        when the mode is self-host and the current tenant has no OpenCelium user with
	 *                                       this user ID any more, also for the owner and for a session JWT without the role
	 *                                       {@code ADMIN}; the security filter chain answers it as a request without a
	 *                                       valid token
	 * @throws ResourceAccessDeniedException without a key when the sender is not the owner, its login passes the rule
	 *                                       "tenant admin", and the stored sender is locked or has no role {@code ADMIN}
	 */
	public void requireConfirmedSender(String userId, AccessRule rule) {
		if (rule.owner().equals(userId)) {
			requireStoredSender(userId);
		}
		else {
			requireConfirmedSender(userId);
		}
	}

	/** The rule for a sender who is not the owner. The stored lock state and roles count for a tenant admin only. */
	void requireConfirmedSender(String userId) {
		if (!passesTenantAdmin(userId)) {
			requireStoredSender(userId);
		}
		else if (!passes(storedTenantAdmin::check, userId)) {
			throw new ResourceAccessDeniedException();
		}
	}

	/**
	 * The access level of an OpenCelium user on a resource, without an operation that needs one, for example for the
	 * access level that a list shows for each resource. The rule "tenant admin" gives admin, the highest access level,
	 * so no access level of the owner and the ACL entries is above it.
	 *
	 * @param userId the ID of the OpenCelium user; the caller gives it, because the authentication uses this feature
	 * @param rule   the owner and the ACL entries of the resource
	 * @return the highest access level of the OpenCelium user on the resource; nothing when the OpenCelium user has no
	 *         access to the resource
	 */
	public Optional<AccessLevel> levelOf(String userId, AccessRule rule) {
		return passesTenantAdmin(userId) ? Optional.of(AccessLevel.ADMIN) : rule.levelOf(userId);
	}

	/**
	 * Reads the owner of a workflow for the checks at the turn of a run. The run uses the access levels of the owner, and
	 * another OpenCelium user can start it, so a login has no effect on the result, also when it is the login of the owner:
	 * the lock state and the roles come from the database of the current tenant. In the cloud mode, core knows no lock and no
	 * role gives an access level, so it reads nothing.
	 *
	 * @param ownerId the user ID of the owner of the workflow
	 * @return the owner with its lock state and its access levels, also when the current tenant has no such OpenCelium user
	 */
	public RunOwner readRunOwner(String ownerId) {
		if (deploymentMode != DeploymentMode.SELF_HOST) {
			return new RunOwner(ownerId, false, false);
		}
		return senders.find(ownerId)
			.map(stored -> new RunOwner(ownerId, stored.locked(), stored.roles().contains(Roles.ADMIN)))
			.orElseGet(() -> new RunOwner(ownerId, true, false));
	}

	/**
	 * Tells if the sender of a run is locked, for the checks at the turn of the run: a lock must also stop the runs that the
	 * sender started before it. The login of the current request has no effect, because a turn has none. A sender that the
	 * current tenant does not have any more counts as locked, also one with a delete mark. No role is an exception. In the
	 * cloud mode, core knows no lock, so it reads nothing.
	 *
	 * @param senderId the user ID of the OpenCelium user who started the run
	 * @return {@code true} when the runs of the sender must not start
	 */
	public boolean isSenderLocked(String senderId) {
		return deploymentMode == DeploymentMode.SELF_HOST && senders.find(senderId).map(StoredSender::locked).orElse(true);
	}

	/**
	 * The access rule as the condition of a query on the stored form of a resource, for a read of the resources that an
	 * OpenCelium user can use. A conditional write uses {@link #accessCondition(String, AccessLevel)}. It matches the
	 * resources for which {@link #levelOf} gives an access level: the condition {@link #listCondition}, and for the
	 * tenant admin each resource. The condition has no tenant clause: the tenant-document access of the query adds it.
	 * It gives no access level, so a caller that needs one reads the owner and the ACL entries of each resource and
	 * asks {@link #levelOf}.
	 *
	 * @param userId the ID of the OpenCelium user; the caller gives it, because the authentication uses this feature
	 * @return the condition of the query
	 */
	public Criteria accessCondition(String userId) {
		Objects.requireNonNull(userId, "userId");
		return passesTenantAdmin(userId) ? new Criteria() : listCondition(userId);
	}

	/**
	 * The access rule as the condition of a conditional write on the stored form of a resource, for an operation that
	 * needs an access level. It matches the resources on which {@link #require} gives an access level that contains the
	 * needed one: the resources that the OpenCelium user owns, each resource with an ACL entry for that user or for each
	 * OpenCelium user of the tenant whose access level contains the needed one, and for the tenant admin each resource.
	 * The database examines the access level in the write itself, so an ACL entry that another write lowers or removes
	 * after the examination of the service makes the write match nothing. An entry with an unknown stored access level
	 * matches nothing. The condition has no tenant clause: the tenant-document access of the query adds it.
	 *
	 * @param userId the ID of the OpenCelium user; the caller gives it, because the authentication uses this feature
	 * @param needed the access level that the operation needs
	 * @return the condition of the query
	 * @throws UnknownSenderException as for {@link #require}
	 */
	public Criteria accessCondition(String userId, AccessLevel needed) {
		Objects.requireNonNull(userId, "userId");
		Objects.requireNonNull(needed, "needed");
		if (passesTenantAdmin(userId, needed)) {
			return new Criteria();
		}
		List<String> containing = Arrays.stream(AccessLevel.values())
			.filter(level -> level.contains(needed))
			.map(StoredAclForm::storedLevel)
			.toList();
		return new Criteria().orOperator(where(StoredAclForm.OWNER).is(userId),
				where(StoredAclForm.ACL).elemMatch(where(StoredAclForm.KIND).is(SubjectKind.USER.stored())
					.and(StoredAclForm.USER_ID).is(userId)
					.and(StoredAclForm.LEVEL).in(containing)),
				where(StoredAclForm.ACL).elemMatch(where(StoredAclForm.KIND).is(SubjectKind.EVERYONE.stored())
					.and(StoredAclForm.LEVEL).in(containing)));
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
		Objects.requireNonNull(userId, "userId");
		return new Criteria().orOperator(where(StoredAclForm.OWNER).is(userId),
				where(StoredAclForm.ACL).elemMatch(where(StoredAclForm.KIND).is(SubjectKind.USER.stored())
					.and(StoredAclForm.USER_ID).is(userId)),
				where(StoredAclForm.ACL).elemMatch(where(StoredAclForm.KIND).is(SubjectKind.EVERYONE.stored())));
	}

	/**
	 * @return {@code true} when the login of the current request passes the rule "tenant admin" and is the login of the
	 *         OpenCelium user with this ID; {@code false} for another OpenCelium user and without a login
	 */
	private boolean passesTenantAdmin(String userId) {
		return passes(tenantAdmin::check, userId);
	}

	/** The rule "tenant admin" for an operation: with the stored sender when the operation needs the access level admin. */
	private boolean passesTenantAdmin(String userId, AccessLevel needed) {
		return needed == AccessLevel.ADMIN ? passes(storedTenantAdmin::check, userId) : passesTenantAdmin(userId);
	}

	private static boolean passes(Predicate<Authentication> rule, String userId) {
		Authentication login = SecurityContextHolder.getContext().getAuthentication();
		return login != null && userId != null && userId.equals(login.getName()) && rule.test(login);
	}

}
