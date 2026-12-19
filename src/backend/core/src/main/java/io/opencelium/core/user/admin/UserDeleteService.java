package io.opencelium.core.user.admin;

import java.util.List;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;

import io.opencelium.core.authz.StoredTenantAdmin;
import io.opencelium.core.config.TerminalText;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.tenant.NoCurrentTenantException;
import io.opencelium.core.user.OwnedResources;
import io.opencelium.core.user.UserSessions;
import io.opencelium.core.user.store.ManagedUsers;
import io.opencelium.core.user.store.NamedUser;
import io.opencelium.core.user.store.UserTotpResult;

/**
 * The delete of an OpenCelium user of the current tenant by an admin, with the order of its steps. The permission rule
 * of the endpoint decides who may call it, and the service asks the rule a second time after its first write.
 * <p>
 * The steps run in this order, so that a delete that stops before its end leaves the user document and a second delete
 * completes it:
 * <ol>
 * <li>The request must name a user of the current tenant that is not the admin, and a new owner of the current tenant
 * that is not that user and has no delete mark. Each refusal changes nothing.</li>
 * <li>The delete mark goes onto the user document, which counts the user as a locked user from then on, so that its
 * password alone starts no session after the removal of its TOTP data. A user that has a mark already, for example
 * after a delete that stopped, keeps it.</li>
 * <li>The service asks the rule "tenant admin" with the stored sender again. The sender can have lost the rule since the
 * first ask, for example because a second admin deleted it or locked it. Each of 2 deletes at the same time writes its
 * mark before it asks, so at most 1 of them passes. A refusal removes the mark that this call put, and no other data
 * changed, so the user document holds what it held before.</li>
 * <li>A delete that passed the second ask sets the mark to its own sender, whatever the mark holds. 2 deletes of the
 * same user can share 1 mark, and the refusal of the delete that put it removes the mark by its sender: without this
 * step the user would be unmarked while the other delete removes its data. After this step that refusal finds another
 * sender in the mark and removes nothing.</li>
 * <li>The sessions end, the TOTP data leave the user document and then their secrets are deleted, the icon is deleted,
 * and each implementation of {@link OwnedResources} gives the resources of the user to the new owner.</li>
 * <li>The user document is deleted last, and the service writes the log line.</li>
 * </ol>
 * The log line holds the usernames of the deleted user, of the new owner and of the sender, as the delete of a user
 * must show who deleted whom. A secret that does not delete stops nothing and writes a warning.
 */
@Service
final class UserDeleteService {

	/** The text in the path of a delete that names the sender in place of its user ID. */
	private static final String ME = "me";

	private static final Log log = LogFactory.getLog(UserDeleteService.class);

	private final ManagedUsers users;

	private final StoredTenantAdmin tenantAdmin;

	private final UserSessions sessions;

	private final SubjectIconService icons;

	private final RemovedTotpSecrets totpSecrets;

	private final List<OwnedResources> ownedResources;

	/** @param ownedResources the implementation of the move of the resources of each feature that has resources */
	UserDeleteService(ManagedUsers users, StoredTenantAdmin tenantAdmin, UserSessions sessions,
			SubjectIconService icons, RemovedTotpSecrets totpSecrets, List<OwnedResources> ownedResources) {
		this.users = users;
		this.tenantAdmin = tenantAdmin;
		this.sessions = sessions;
		this.icons = icons;
		this.totpSecrets = totpSecrets;
		this.ownedResources = List.copyOf(ownedResources);
	}

	/**
	 * Deletes the OpenCelium user and gives its resources to the new owner. A second call for an OpenCelium user whose
	 * delete stopped completes it.
	 *
	 * @param senderId   the user ID of the admin who sends the request, for the log line and as the default new owner
	 * @param id         the user ID of the OpenCelium user to delete, or {@value #ME} for the sender
	 * @param newOwnerId the user ID of the new owner; {@code null} for the sender
	 * @throws AuthenticationException when the second ask finds that the database does not hold the sender any more
	 * @throws AccessDeniedException   when the second ask finds that the sender does not pass the rule any more
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	DeleteResult delete(String senderId, String id, String newOwnerId) {
		if (ME.equals(id)) {
			return new DeleteResult.OwnDelete();
		}
		Optional<NamedUser> found = users.findNamed(id);
		if (found.isEmpty()) {
			return new DeleteResult.NotFound();
		}
		NamedUser target = found.get();
		if (target.id().equals(senderId)) {
			return new DeleteResult.OwnDelete();
		}
		Optional<NamedUser> sender = users.findNamed(senderId);
		// A new owner with a delete mark counts as a deleted user. Without a new owner in the request the sender is the
		// new owner. A sender that the database does not hold any more, or that has a delete mark, is no reason for a
		// refusal here: the second ask below gives it its own answer.
		Optional<NamedUser> newOwner = newOwnerId == null ? sender : users.findNamedWithoutDeleteMark(newOwnerId);
		String newOwnerUserId = newOwnerId == null ? senderId : newOwner.map(NamedUser::id).orElse(null);
		if (newOwnerUserId == null || newOwnerUserId.equals(target.id())) {
			return new DeleteResult.UnknownNewOwner();
		}
		boolean marked = users.markDeleted(target.id(), senderId);
		askTheRuleAgain(target, senderId, marked);
		users.claimDeleteMark(target.id(), senderId);
		sessions.endAll(target.id());
		if (users.removeTotp(target.id()) instanceof UserTotpResult.Removed removed) {
			totpSecrets.deleteAll(removed);
		}
		icons.delete(IconKind.USERS, target.id());
		for (OwnedResources resources : ownedResources) {
			resources.move(target.id(), newOwnerUserId);
		}
		users.delete(target.id());
		log.info("The OpenCelium user " + printable(sender, senderId) + " deleted the OpenCelium user "
				+ printable(found, id) + " and gave its resources to the OpenCelium user "
				+ printable(newOwner, newOwnerUserId) + ".");
		return new DeleteResult.Deleted();
	}

	/**
	 * Asks the rule "tenant admin" with the stored sender for the second time. A refusal removes the delete mark that
	 * this call put, and the refusal leaves the method: the response is the answer of the rule.
	 */
	private void askTheRuleAgain(NamedUser target, String senderId, boolean marked) {
		try {
			tenantAdmin.require();
		}
		catch (AccessDeniedException | AuthenticationException refusal) {
			if (marked) {
				removeTheMark(target, senderId, refusal);
			}
			throw refusal;
		}
	}

	/**
	 * Removes the delete mark after a refusal. A mark that stays locks the user until a second delete completes it, so a
	 * failure of the removal writes a warning, and the refusal stays the answer.
	 */
	private void removeTheMark(NamedUser target, String senderId, RuntimeException refusal) {
		try {
			users.removeDeleteMark(target.id(), senderId);
		}
		catch (RuntimeException failure) {
			refusal.addSuppressed(failure);
			log.warn("The delete mark of the OpenCelium user " + target.id() + " did not go away after the refusal of the"
					+ " delete; the OpenCelium user stays locked until a delete completes.", failure);
		}
	}

	/** The username for the log line, safe for a terminal; the user ID for a user that the database does not hold. */
	private static String printable(Optional<NamedUser> user, String userId) {
		return TerminalText.printable(user.map(NamedUser::username).orElse(userId));
	}

}
