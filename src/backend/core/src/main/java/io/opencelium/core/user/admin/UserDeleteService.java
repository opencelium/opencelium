package io.opencelium.core.user.admin;

import java.util.List;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;

import io.opencelium.common.text.TerminalText;
import io.opencelium.core.authz.StoredTenantAdmin;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.user.OwnedResources;
import io.opencelium.core.user.UserSessions;
import io.opencelium.core.user.store.ManagedUsers;
import io.opencelium.core.user.store.NamedUser;
import io.opencelium.core.user.store.UserTotpResult;

@Service
final class UserDeleteService {

	private static final String ME = "me";

	private static final Log log = LogFactory.getLog(UserDeleteService.class);

	private final ManagedUsers users;

	private final StoredTenantAdmin tenantAdmin;

	private final UserSessions sessions;

	private final SubjectIconService icons;

	private final RemovedTotpSecrets totpSecrets;

	private final List<OwnedResources> ownedResources;

	UserDeleteService(ManagedUsers users, StoredTenantAdmin tenantAdmin, UserSessions sessions,
			SubjectIconService icons, RemovedTotpSecrets totpSecrets, List<OwnedResources> ownedResources) {
		this.users = users;
		this.tenantAdmin = tenantAdmin;
		this.sessions = sessions;
		this.icons = icons;
		this.totpSecrets = totpSecrets;
		this.ownedResources = List.copyOf(ownedResources);
	}

	DeleteResult delete(String senderId, String id, String newOwnerId) {
		if (ME.equals(id)) {
			return new DeleteResult.OwnDelete();
		}
		Optional<NamedUser> found = users.findNamed(id);
		if (found.isEmpty()) {
			return new DeleteResult.NotFound();
		}
		NamedUser target = found.get();
		// The ID of the user document: MongoDB also finds a user when the path has its ID in upper case.
		if (target.id().equals(senderId)) {
			return new DeleteResult.OwnDelete();
		}
		Optional<NamedUser> sender = users.findNamed(senderId);
		// A deleted sender is no refusal here: the second check of the rule gives it the answer to an invalid token.
		Optional<NamedUser> newOwner = newOwnerId == null ? sender : users.findNamedWithoutDeleteMark(newOwnerId);
		String newOwnerUserId = newOwnerId == null ? senderId : newOwner.map(NamedUser::id).orElse(null);
		if (newOwnerUserId == null || newOwnerUserId.equals(target.id())) {
			return new DeleteResult.UnknownNewOwner();
		}
		// First: the user then counts as locked, so its password alone starts no session after its TOTP data are gone.
		boolean marked = users.markDeleted(target.id(), senderId);
		// After the mark: of 2 admins who delete each other at the same time, at most 1 passes.
		askTheRuleAgain(target, senderId, marked);
		// The mark can be from the delete of another admin, whose refusal would remove it while this delete removes the
		// data.
		users.claimDeleteMark(target.id(), senderId);
		sessions.endAll(target.id());
		if (users.removeTotp(target.id()) instanceof UserTotpResult.Removed removed) {
			totpSecrets.deleteAll(removed);
		}
		icons.delete(IconKind.USERS, target.id());
		for (OwnedResources resources : ownedResources) {
			resources.move(target.id(), newOwnerUserId);
		}
		// Last: a delete that stops before this leaves the user locked, and a second delete completes it.
		users.delete(target.id());
		// With the usernames: after the delete, the user ID names nobody.
		log.info("The OpenCelium user " + printable(sender, senderId) + " deleted the OpenCelium user "
				+ printable(found, id) + " and gave its resources to the OpenCelium user "
				+ printable(newOwner, newOwnerUserId) + ".");
		return new DeleteResult.Deleted();
	}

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

	private static String printable(Optional<NamedUser> user, String userId) {
		return TerminalText.printable(user.map(NamedUser::username).orElse(userId));
	}

}
