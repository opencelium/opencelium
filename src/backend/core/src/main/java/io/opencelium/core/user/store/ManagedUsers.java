package io.opencelium.core.user.store;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.user.RoleMappingLinks;
import io.opencelium.core.user.UserAccount;

@Service
public final class ManagedUsers {

	private static final int MAKE_ATTEMPTS = 3;

	private static final int UNDO_ATTEMPTS = 3;

	private static final Log log = LogFactory.getLog(ManagedUsers.class);

	private final UserRepository users;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	private final List<RoleMappingLinks> roleMappingLinks;

	ManagedUsers(UserRepository users, CurrentTenant currentTenant, Clock clock,
			List<RoleMappingLinks> roleMappingLinks) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.clock = clock;
		this.roleMappingLinks = List.copyOf(roleMappingLinks);
	}

	public List<NamedUser> readNamed() {
		return users.findAllNamed();
	}

	public List<ManagedUser> readAll() {
		return users.findAll().stream().map(ManagedUser::of).toList();
	}

	public UserMakeResult make(NewUser user) {
		String email = UserDocument.lowerCaseEmail(user.email());
		for (int attempt = 0; attempt < MAKE_ATTEMPTS; attempt++) {
			if (inUse(user.username(), UserDocument.lowerCaseEmail(user.username()))) {
				return new UserMakeResult.UsernameTaken();
			}
			if (email != null && heldByAnotherUser(users, null, email)) {
				return new UserMakeResult.EmailTaken();
			}
			try {
				UserDocument made = users.insert(new UserDocument(null, currentTenant.get().value(), user.username(),
						email, user.passwordHash(), user.roles(), false, clock.instant()));
				return new UserMakeResult.Made(ManagedUser.of(made));
			}
			catch (DuplicateKeyException ex) {
				// Another request took the username or the email after the check: the next attempt finds out which.
			}
		}
		throw new IllegalStateException("No OpenCelium user was made after " + MAKE_ATTEMPTS + " attempts.");
	}

	public UserChangeResult change(String id, UserChange change) {
		if (change.isEmpty()) {
			Optional<UserDocument> user = users.findById(id);
			return user.isPresent() ? new UserChangeResult.Changed(ManagedUser.of(user.get()))
					: new UserChangeResult.NotFound();
		}
		UserChange toWrite = change;
		boolean checksRoles = change.roles() != null;
		if (change.email() != null || checksRoles) {
			Optional<UserDocument> stored = users.findById(id);
			if (stored.isEmpty()) {
				return new UserChangeResult.NotFound();
			}
			if (checksRoles && hasRolesSetByLogin(stored.get())) {
				if (!change.roles().equals(stored.get().roles())) {
					return new UserChangeResult.RolesSetByLogin();
				}
				toWrite = toWrite.withoutRoles();
			}
			if (change.email() != null) {
				if (change.email().equals(stored.get().email())) {
					// Else an edit that sends each field again would remove the mark of an email that the user set
					// itself, and the email link of an OIDC login would trust that email.
					toWrite = toWrite.withoutEmail();
				}
				// The ID of the stored user: the path can have the same ID in upper case.
				else if (heldByAnotherUser(users, stored.get().id(), change.email())) {
					return new UserChangeResult.EmailTaken();
				}
			}
			if (toWrite.isEmpty()) {
				return new UserChangeResult.Changed(ManagedUser.of(stored.get()));
			}
		}
		Optional<UserDocument> written;
		try {
			written = users.changeFields(id, toWrite);
		}
		catch (DuplicateKeyException ex) {
			// Only the index of the emails can refuse this change: another request took the email after the check.
			return new UserChangeResult.EmailTaken();
		}
		if (written.isEmpty()) {
			return new UserChangeResult.NotFound();
		}
		UserDocument before = written.get();
		if (undoWhenLastAdminLeft(before, toWrite, "The change of the OpenCelium user " + before.id())) {
			return new UserChangeResult.LastAdmin();
		}
		return new UserChangeResult.Changed(ManagedUser.of(before.changedBy(toWrite)));
	}

	/**
	 * The check comes after the write: before it, each of 2 changes at the same time would still count the admin of the
	 * other one. When core stops before the undo, the tenant can stay without an unlocked admin.
	 */
	boolean undoWhenLastAdminLeft(UserDocument before, UserChange written, String cause) {
		UserDocument after = before.changedBy(written);
		if (isUnlockedAdmin(before) && !isUnlockedAdmin(after) && users.countUnlockedWithRole(Roles.ADMIN) == 0) {
			log.warn(cause + " would leave the tenant without an unlocked admin. The store " + undo(written, before)
					+ ".");
			return true;
		}
		return false;
	}

	private boolean hasRolesSetByLogin(UserDocument user) {
		if (user.passwordHash() != null) {
			return false;
		}
		UserAccount.LdapLink ldapLink = user.ldapLink() == null ? null
				: new UserAccount.LdapLink(user.ldapLink().directoryId(), user.ldapLink().dn());
		List<String> issuers = user.oidcLinks().stream().map(UserDocument.OidcLink::issuer).toList();
		return roleMappingLinks.stream().anyMatch(links -> links.hasRoleMapping(ldapLink, issuers));
	}

	public UserPasswordResult replacePassword(String id, String passwordHash) {
		Optional<UserDocument> before = users.replacePasswordHashIfLocal(id, passwordHash);
		if (before.isPresent()) {
			return new UserPasswordResult.Replaced(before.get().id());
		}
		return users.findById(id).isPresent() ? new UserPasswordResult.NotLocal() : new UserPasswordResult.NotFound();
	}

	public UserTotpResult removeTotp(String id) {
		Optional<UserDocument> before = users.unsetTotp(id);
		if (before.isPresent()) {
			return new UserTotpResult.Removed(before.get().id(), secretsOf(before.get().totp()));
		}
		return users.findById(id).isPresent() ? new UserTotpResult.NoTotpData() : new UserTotpResult.NotFound();
	}

	public Optional<NamedUser> findNamed(String id) {
		return users.findNamedById(id);
	}

	public Optional<NamedUser> findNamedWithoutDeleteMark(String id) {
		return users.findNamedWithoutDeleteMarkById(id);
	}

	public boolean markDeleted(String id, String senderId) {
		return users.putDeleteMark(id, senderId) == 1;
	}

	public void claimDeleteMark(String id, String senderId) {
		users.setDeleteMark(id, senderId);
	}

	public void removeDeleteMark(String id, String senderId) {
		users.removeDeleteMark(id, senderId);
	}

	public void delete(String id) {
		users.deleteById(id);
	}

	private static List<SecretReference> secretsOf(UserDocument.Totp totp) {
		List<SecretReference> secrets = new ArrayList<>(totp.recoveryCodes());
		if (totp.secret() != null) {
			secrets.add(totp.secret());
		}
		return secrets;
	}

	private String undo(UserChange written, UserDocument before) {
		UserChange remaining = written;
		for (int attempt = 0; attempt < UNDO_ATTEMPTS && !remaining.isEmpty(); attempt++) {
			try {
				if (users.restoreFieldsIfUnchanged(before.id(), remaining, before) == 1) {
					return remaining.equals(written) ? "undid the change"
							: "undid the change in part, because the old email is taken or a field has a newer value";
				}
				Optional<UserDocument> current = users.findById(before.id());
				if (current.isEmpty()) {
					break;
				}
				remaining = current.get().stillHeldFrom(remaining);
			}
			catch (DuplicateKeyException ex) {
				// Another user took the old email. The lock state and the roles must still come back.
				remaining = remaining.withoutEmail();
			}
		}
		return "did not undo the change, because another write changed the user";
	}

	/**
	 * A login looks for a username before an email, so a username that is the email of another user would take the
	 * login of that user. Reads all usernames of the tenant, because a query compares a username with its letter case.
	 */
	static boolean heldByAnotherUser(UserRepository users, String userId, String email) {
		return users.findIdsByUsernameOrEmail(email, email).stream().anyMatch(holder -> !holder.equals(userId))
				|| users.findAllNamed().stream().anyMatch(user -> !user.id().equals(userId)
						&& email.equals(UserDocument.lowerCaseEmail(user.username())));
	}

	private static boolean isUnlockedAdmin(UserDocument user) {
		return !user.isLoginRefused() && user.roles().contains(Roles.ADMIN);
	}

	private boolean inUse(String username, String email) {
		return !users.findIdsByUsernameOrEmail(username, email).isEmpty();
	}

}
