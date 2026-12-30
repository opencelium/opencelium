package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.Collection;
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

@Component
public final class ResourceAccess {

	private final TenantAdmin tenantAdmin;

	private final StoredTenantAdmin storedTenantAdmin;

	private final DeploymentMode deploymentMode;

	private final StoredSenders senders;

	ResourceAccess(TenantAdmin tenantAdmin, StoredTenantAdmin storedTenantAdmin, OpenCeliumProperties properties,
			StoredSenders senders) {
		this.tenantAdmin = tenantAdmin;
		this.storedTenantAdmin = storedTenantAdmin;
		this.deploymentMode = properties.deploymentMode();
		this.senders = senders;
	}

	/** Empty without access: the feature must then answer as for an unknown key. */
	public Optional<AccessLevel> require(String userId, AccessRule rule, AccessLevel needed) {
		Optional<AccessLevel> level = passesTenantAdmin(userId, needed) ? Optional.of(AccessLevel.ADMIN)
				: rule.levelOf(userId);
		if (level.isPresent() && !level.get().contains(needed)) {
			throw new ResourceAccessDeniedException();
		}
		return level;
	}

	/** The rule "tenant admin" does not apply here, on purpose. */
	public void requireSelf(String userId, String subjectUserId) {
		if (userId == null || !userId.equals(subjectUserId)) {
			throw new ResourceAccessDeniedException();
		}
	}

	/**
	 * The start of a request already refuses a deleted sender, but a delete can also come while the request runs. A share
	 * asks before the lookup of the key, so that such a sender gets the same answer for each key.
	 */
	public void requireStoredSender(String userId) {
		if (deploymentMode == DeploymentMode.SELF_HOST && senders.find(userId).isEmpty()) {
			throw new UnknownSenderException();
		}
	}

	/**
	 * For the start and the stop of a run. Examines no access level: ask {@link #require} first, and ask again directly
	 * before the write.
	 */
	public void requireConfirmedSender(String userId, AccessRule rule) {
		if (rule.owner().equals(userId)) {
			requireStoredSender(userId);
		}
		else {
			requireConfirmedSender(userId);
		}
	}

	/**
	 * For a change or a delete, which stays after the session JWT of its sender, and for a connector test, which sends
	 * the stored credentials: a lock refuses the owner too. Examines no access level: ask {@link #require} first. Ask
	 * again directly before the write, because the body of a request can arrive slowly.
	 */
	public void requireActiveSender(String userId, AccessRule rule) {
		requireConfirmedSender(userId, rule);
		requireUnlockedSender(userId);
	}

	/**
	 * As {@link #requireActiveSender}, for all resources of 1 request. 1 resource of another owner is sufficient to
	 * examine also the stored role of a tenant admin.
	 */
	public void requireActiveSenderForOwners(String userId, Collection<String> owners) {
		if (owners.stream().allMatch(owner -> owner.equals(userId))) {
			requireStoredSender(userId);
		}
		else {
			requireConfirmedSender(userId);
		}
		requireUnlockedSender(userId);
	}

	/**
	 * For the start of each request, and again before the write of a share, of an upload that replaces invokers and of
	 * the own icon. Does not examine the stored roles: a removed role applies at the next refresh, and {@link #require}
	 * reads the stored role for {@link AccessLevel#ADMIN} itself.
	 */
	public void requireUnlockedSender(String userId) {
		if (deploymentMode == DeploymentMode.SELF_HOST
				&& senders.find(userId).orElseThrow(UnknownSenderException::new).locked()) {
			throw new ResourceAccessDeniedException();
		}
	}

	void requireConfirmedSender(String userId) {
		if (!passesTenantAdmin(userId)) {
			requireStoredSender(userId);
		}
		else if (!passes(storedTenantAdmin::check, userId)) {
			throw new ResourceAccessDeniedException();
		}
	}

	public Optional<AccessLevel> levelOf(String userId, AccessRule rule) {
		return passesTenantAdmin(userId) ? Optional.of(AccessLevel.ADMIN) : rule.levelOf(userId);
	}

	/** A login must not count here: another OpenCelium user can start the run. */
	public RunOwner readRunOwner(String ownerId) {
		if (deploymentMode != DeploymentMode.SELF_HOST) {
			return new RunOwner(ownerId, false, false);
		}
		return senders.find(ownerId)
			.map(stored -> new RunOwner(ownerId, stored.locked(), stored.roles().contains(Roles.ADMIN)))
			.orElseGet(() -> new RunOwner(ownerId, true, false));
	}

	/** A lock must also stop the runs that the sender started before it. */
	public boolean isSenderLocked(String senderId) {
		return deploymentMode == DeploymentMode.SELF_HOST && senders.find(senderId).map(StoredSender::locked).orElse(true);
	}

	/**
	 * Each access level matches, also {@code view}, so only for a read: a write needs the condition with the level.
	 * Without a tenant clause: the tenant-document access of the query adds it.
	 */
	public Criteria accessCondition(String userId) {
		Objects.requireNonNull(userId, "userId");
		return passesTenantAdmin(userId) ? new Criteria() : listCondition(userId);
	}

	/**
	 * The database examines the access level in the operation itself, so an ACL entry that another write lowers makes a
	 * write match nothing.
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

	/** The rule "tenant admin" does not apply here, on purpose. */
	public Criteria listCondition(String userId) {
		Objects.requireNonNull(userId, "userId");
		return new Criteria().orOperator(where(StoredAclForm.OWNER).is(userId),
				where(StoredAclForm.ACL).elemMatch(where(StoredAclForm.KIND).is(SubjectKind.USER.stored())
					.and(StoredAclForm.USER_ID).is(userId)),
				where(StoredAclForm.ACL).elemMatch(where(StoredAclForm.KIND).is(SubjectKind.EVERYONE.stored())));
	}

	private boolean passesTenantAdmin(String userId) {
		return passes(tenantAdmin::check, userId);
	}

	/**
	 * An ACL entry stays after the session JWT of its sender expires, so the change of an ACL entry needs the stored
	 * sender.
	 */
	private boolean passesTenantAdmin(String userId, AccessLevel needed) {
		return needed == AccessLevel.ADMIN ? passes(storedTenantAdmin::check, userId) : passesTenantAdmin(userId);
	}

	/**
	 * The login counts only for its own user ID: for another OpenCelium user, only the owner and the ACL entries count.
	 */
	private static boolean passes(Predicate<Authentication> rule, String userId) {
		Authentication login = SecurityContextHolder.getContext().getAuthentication();
		return login != null && userId != null && userId.equals(login.getName()) && rule.test(login);
	}

}
