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
import io.opencelium.core.tenant.NoCurrentTenantException;
import io.opencelium.core.user.RoleMappingLinks;
import io.opencelium.core.user.UserAccount;

/**
 * The entry of the store part for the other parts of the user feature, the admin part and the directory part. It gives
 * the admin part the data of each OpenCelium user of the current tenant as {@link ManagedUser}, makes a local OpenCelium
 * user, changes the email, the roles and the lock state of an OpenCelium user under the last admin rule, replaces the
 * password of a local OpenCelium user, removes the TOTP data of an OpenCelium user, and gives the operations of the
 * delete of an OpenCelium user: the delete mark and the delete of the user document. It gives the directory part the
 * user ID and the username of each OpenCelium user as {@link NamedUser} and nothing else of a user. It gives a part no
 * password hash, no link of an IdP or of an LDAP directory, and no stored type. Of the TOTP data it gives only the
 * secret references of the removal, so that the caller deletes the secrets. Another feature cannot use it, because the
 * sub-package of this class has no name for other features.
 */
@Service
public final class ManagedUsers {

	/**
	 * How often the make reads the users again when an index refused the new user, because another make took the
	 * username or the email after the read.
	 */
	private static final int MAKE_ATTEMPTS = 3;

	/** How often the undo of a change that the last admin rule refuses writes again after a refusal or an index error. */
	private static final int UNDO_ATTEMPTS = 3;

	private static final Log log = LogFactory.getLog(ManagedUsers.class);

	private final UserRepository users;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	private final List<RoleMappingLinks> roleMappingLinks;

	/**
	 * @param roleMappingLinks the implementations of the contract of role mapping, each for the links of its own kind;
	 *                         the authentication gives 1 for the LDAP links and 1 for the OIDC links in each deployment
	 *                         mode
	 */
	ManagedUsers(UserRepository users, CurrentTenant currentTenant, Clock clock,
			List<RoleMappingLinks> roleMappingLinks) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.clock = clock;
		this.roleMappingLinks = List.copyOf(roleMappingLinks);
	}

	/**
	 * Reads the user ID and the username of each OpenCelium user of the current tenant in 1 query, also of a locked
	 * OpenCelium user and of an OpenCelium user without a password, and nothing else of the users. An OpenCelium user of
	 * another tenant is not in the result.
	 *
	 * @return the OpenCelium users of the current tenant, in no defined order
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public List<NamedUser> readNamed() {
		return users.findAllNamed();
	}

	/**
	 * Reads each OpenCelium user of the current tenant, also a locked one and one without a password. An OpenCelium user
	 * of another tenant is not in the result.
	 *
	 * @return the OpenCelium users of the current tenant, in no defined order
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public List<ManagedUser> readAll() {
		return users.findAll().stream().map(ManagedUser::of).toList();
	}

	/**
	 * Makes a local OpenCelium user in the current tenant that is not locked. The user is new only when no other user of
	 * the tenant has the username as its username or as its email, and has the email as its email or as its username. A
	 * login reads a name as a username before it reads it as an email, so a username that is the email of another user
	 * would take the login of that user by email. The comparison of 2 usernames respects upper case and lower case, and
	 * each comparison with an email does not. A username in use is reported before an email in use.
	 * <p>
	 * 2 makes at the same time can pass the check with the same username or the same email. The unique indexes of the
	 * users refuse the second, and the make then checks again, so that it reports the value in use and never fails with
	 * the error of the index. The index error holds the value, so the make does not write it anywhere.
	 *
	 * @return the new user, or the value that another user has already
	 * @throws NoCurrentTenantException when no tenant is current
	 */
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
				// An index refused the user: another make took the username or the email after the check. The next
				// attempt finds out which, and reports it.
			}
		}
		throw new IllegalStateException("No OpenCelium user was made after " + MAKE_ATTEMPTS + " attempts.");
	}

	/**
	 * Changes the email, the roles and the lock state of an OpenCelium user of the current tenant: it writes only the
	 * fields that the change names, in 1 conditional update, and the other fields keep their values. A change without a
	 * field writes nothing and gives the user as it is. An email that the user holds already, in any letter case, is no
	 * change of the email: the store does not write it, so that an email that the user set itself keeps its mark.
	 * <p>
	 * The new email must not be the email or the username of another user, in any letter case: the same rule as the
	 * make. The email or the username of the changed user itself is no reason to refuse. A change that the check let
	 * pass can still meet an index that refuses the email, because another write took it after the check. The result is
	 * then the email in use, and no error of the index leaves here, because that error holds the value.
	 * <p>
	 * The last admin rule: the tenant always keeps 1 unlocked user with the role {@code ADMIN}. A change that makes an
	 * unlocked admin a locked user or a user without the role cannot be checked before the write, because 2 changes at the
	 * same time can each leave the other admin in place. So the store writes the change, counts the unlocked admins, and
	 * with 0 it writes the values of the user before the change back, in 1 conditional update that applies only while the
	 * user still holds the values of this change, and gives the result {@link UserChangeResult.LastAdmin}. When the update
	 * cannot restore the email, or a field has another value since, the undo goes on with the fields that it can restore;
	 * the lock state and the roles of the last admin rule come first in this. Of 2 such changes at the same time, 1 or 2
	 * are refused, and the tenant never stays without an unlocked admin. The store writes 1 warning to the application
	 * log for each such change, which says what the undo did; it names the user ID and no other data of the user.
	 * <p>
	 * The roles of a mapped OpenCelium user are no field of the change: an OpenCelium user without a password, with a link
	 * whose role mapping exists, gets its roles from each login. A change with roles that differ from the stored roles, as
	 * a set, gives {@link UserChangeResult.RolesSetByLogin} and writes nothing. Roles that equal the stored roles are no
	 * change of the roles, so the store writes the other fields of the change.
	 *
	 * @param id the user ID of the OpenCelium user; a text that is no user ID of the current tenant gives
	 *           {@link UserChangeResult.NotFound}
	 * @throws NoCurrentTenantException when no tenant is current
	 */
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
					// The same email again is no change of the email: the mark of an email that the user set itself
					// stays, so that an edit that sends each field again does not make the email link trust that email.
					toWrite = toWrite.withoutEmail();
				}
				// The user ID of the stored user: the text of the caller can be the same ID in another letter case.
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
			// The change writes no username and no link, so only the index of the emails refuses it: another write took
			// the email after the check.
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
	 * The last admin rule after a write that the caller already made: when the write took an unlocked admin its role
	 * {@code ADMIN} or its unlocked state, and no unlocked admin of the tenant is left, the store writes the values of
	 * the user before the write back, and writes 1 warning to the application log. The warning names the cause that the
	 * caller gives, which holds the user ID, says what the undo did, and holds no other data of the user. The classes of
	 * the store that write the roles at a login use it, so that the rule has 1 place.
	 *
	 * @param before  the user as it was before the write
	 * @param written the change that the write made
	 * @param cause   the start of the warning: what the write was, with the user ID
	 * @return {@code true} when the rule refused the write and the store undid it as far as it can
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

	/**
	 * Whether a login sets the roles of the user: the user has no password in core, and its LDAP link or one of its OIDC
	 * links has role mapping. A user with a password keeps the roles that an admin gave it.
	 */
	private boolean hasRolesSetByLogin(UserDocument user) {
		if (user.passwordHash() != null) {
			return false;
		}
		UserAccount.LdapLink ldapLink = user.ldapLink() == null ? null
				: new UserAccount.LdapLink(user.ldapLink().directoryId(), user.ldapLink().dn());
		List<String> issuers = user.oidcLinks().stream().map(UserDocument.OidcLink::issuer).toList();
		return roleMappingLinks.stream().anyMatch(links -> links.hasRoleMapping(ldapLink, issuers));
	}

	/**
	 * Replaces the password hash of a local OpenCelium user of the current tenant, in 1 conditional update that writes
	 * no other field: the lock state, the roles, the email and the TOTP data stay. A user is local when it has a password
	 * hash and no link to an LDAP directory or to an IdP; the update applies only to such a user, so that a link that
	 * another write adds in between never gets a password. The store does not end the sessions of the user: the caller
	 * does that after this write.
	 *
	 * @param id           the user ID of the OpenCelium user; a text that is no user ID of the current tenant gives
	 *                     {@link UserPasswordResult.NotFound}
	 * @param passwordHash the new password hash in the format of the password encoder
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public UserPasswordResult replacePassword(String id, String passwordHash) {
		Optional<UserDocument> before = users.replacePasswordHashIfLocal(id, passwordHash);
		if (before.isPresent()) {
			return new UserPasswordResult.Replaced(before.get().id());
		}
		return users.findById(id).isPresent() ? new UserPasswordResult.NotLocal() : new UserPasswordResult.NotFound();
	}

	/**
	 * Removes the TOTP data of an OpenCelium user of the current tenant, in 1 conditional update: the data of TOTP on
	 * and the data of a setup that is not confirmed. The update gives the removed data from the same operation of the
	 * database, so the references of the result are exactly the references that this removal took away, also when a
	 * login uses a recovery code or a setup starts at the same time. The store deletes no secret: the caller does that
	 * after this write, so that a failed delete leaves a secret without a reference and never a reference without a
	 * secret.
	 *
	 * @param id the user ID of the OpenCelium user; a text that is no user ID of the current tenant gives
	 *           {@link UserTotpResult.NotFound}
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public UserTotpResult removeTotp(String id) {
		Optional<UserDocument> before = users.unsetTotp(id);
		if (before.isPresent()) {
			return new UserTotpResult.Removed(before.get().id(), secretsOf(before.get().totp()));
		}
		return users.findById(id).isPresent() ? new UserTotpResult.NoTotpData() : new UserTotpResult.NotFound();
	}

	/**
	 * Reads the user ID and the username of 1 OpenCelium user of the current tenant, also of an OpenCelium user with a
	 * delete mark, and nothing else of the user. The user ID of the result is the one that the user document holds, which
	 * can differ in letter case from the text that the caller gave.
	 *
	 * @param id the text of a user ID; a text that is no user ID of the current tenant gives no user
	 * @return the OpenCelium user; nothing when the current tenant has no OpenCelium user with this ID
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public Optional<NamedUser> findNamed(String id) {
		return users.findNamedById(id);
	}

	/**
	 * Reads the user ID and the username of 1 OpenCelium user of the current tenant, like {@link #findNamed}, but an
	 * OpenCelium user with a delete mark counts as a deleted user and is not found.
	 *
	 * @param id the text of a user ID; a text that is no user ID of the current tenant gives no user
	 * @return the OpenCelium user; nothing when the current tenant has no OpenCelium user with this ID, or the user has a
	 *         delete mark
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public Optional<NamedUser> findNamedWithoutDeleteMark(String id) {
		return users.findNamedWithoutDeleteMarkById(id);
	}

	/**
	 * Puts the delete mark on an OpenCelium user of the current tenant, in 1 conditional update. From then on the user
	 * document counts as a deleted OpenCelium user for the stored sender, for the read of a user by its ID, and for a TOTP
	 * setup, and as a locked OpenCelium user for a login and for the last admin rule. An OpenCelium user that has the mark
	 * keeps it, so that a delete that stopped stays visible and a refusal of this delete cannot remove a mark that it did
	 * not put. A delete that goes on takes the mark with {@link #claimDeleteMark}.
	 *
	 * @param id       the user ID of the OpenCelium user, as {@link #findNamed} gives it
	 * @param senderId the user ID of the OpenCelium user that deletes the user
	 * @return {@code true} when this call put the mark; {@code false} when the user has the mark already, or the user
	 *         does not exist
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public boolean markDeleted(String id, String senderId) {
		return users.putDeleteMark(id, senderId) == 1;
	}

	/**
	 * Sets the delete mark of an OpenCelium user of the current tenant to the sender, whatever the user document holds
	 * now, also no mark. A delete that goes on calls it after its last refusal is behind it, and before it removes data:
	 * 2 deletes of the same user can share 1 mark, and the refusal of the delete that put the mark must not remove it
	 * while the other delete removes the data. After this call that refusal finds another user ID in the mark and removes
	 * nothing. An OpenCelium user that does not exist is no error.
	 *
	 * @param id       the user ID of the OpenCelium user, as {@link #findNamed} gives it
	 * @param senderId the user ID of the OpenCelium user that deletes the user
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public void claimDeleteMark(String id, String senderId) {
		users.setDeleteMark(id, senderId);
	}

	/**
	 * Removes the delete mark that {@link #markDeleted} put for the sender, and writes no other field, so that the user
	 * document holds exactly the data that it held before the mark. A mark of another sender stays.
	 *
	 * @param id       the user ID of the OpenCelium user, as {@link #findNamed} gives it
	 * @param senderId the user ID that the mark holds
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public void removeDeleteMark(String id, String senderId) {
		users.removeDeleteMark(id, senderId);
	}

	/**
	 * Deletes the user document of an OpenCelium user of the current tenant, with its LDAP link and its OIDC links. The
	 * caller deletes the other data of the OpenCelium user first, so that a delete that stops leaves the user document
	 * with its delete mark and a second delete completes it. An OpenCelium user that does not exist is no error.
	 *
	 * @param id the user ID of the OpenCelium user, as {@link #findNamed} gives it
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public void delete(String id) {
		users.deleteById(id);
	}

	/** @return the TOTP secret and each unused recovery code of the TOTP data, as the references of their secrets */
	private static List<SecretReference> secretsOf(UserDocument.Totp totp) {
		List<SecretReference> secrets = new ArrayList<>(totp.recoveryCodes());
		if (totp.secret() != null) {
			secrets.add(totp.secret());
		}
		return secrets;
	}

	/**
	 * Writes the values of the user before the change back, in 1 conditional update for each attempt, up to
	 * {@value #UNDO_ATTEMPTS} attempts. The update applies only to the fields that still hold the values of the change.
	 * <ul>
	 * <li>When the unique index of the emails refuses the old email, because another user took it since, the next attempt
	 * leaves the email out: the lock state and the roles, which the last admin rule needs, come back, and the email of
	 * the change stays.</li>
	 * <li>When the update matches no user, because another write changed a field of the user since, the next attempt
	 * undoes only the fields that still hold the values of the change. A field that another write changed keeps that
	 * write.</li>
	 * </ul>
	 * No error of the index leaves here, because it holds the email.
	 *
	 * @param written the change that the store wrote
	 * @param before  the user as it was before that write
	 * @return the text for the log line that says what the undo did
	 */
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
				// Another user took the old email. The next attempt restores the other fields.
				remaining = remaining.withoutEmail();
			}
		}
		return "did not undo the change, because another write changed the user";
	}

	/**
	 * The rule of the email that the make of an OpenCelium user, the change of an OpenCelium user and the change of the
	 * own email share: a user other than the one with this user ID must not have the text as its email or as its
	 * username, in any letter case. A login reads a name as a username before it reads it as an email, so a username that
	 * is the email of another user would take the login of that user by email.
	 * <p>
	 * The database compares usernames case-sensitively, so this method reads the usernames of the tenant and compares
	 * them in the form in which core keeps an email.
	 *
	 * @param users  the repository that holds the users
	 * @param userId the user ID of the user that gets the email, as the stored user has it; {@code null} for a new user
	 * @param email  the email in lower case
	 * @return whether a user other than this one has the text as its email, or as its username
	 */
	static boolean heldByAnotherUser(UserRepository users, String userId, String email) {
		return users.findIdsByUsernameOrEmail(email, email).stream().anyMatch(holder -> !holder.equals(userId))
				|| users.findAllNamed().stream().anyMatch(user -> !user.id().equals(userId)
						&& email.equals(UserDocument.lowerCaseEmail(user.username())));
	}

	private static boolean isUnlockedAdmin(UserDocument user) {
		return !user.isLoginRefused() && user.roles().contains(Roles.ADMIN);
	}

	/**
	 * @param username the text that no user may have as its username
	 * @param email    the text that no user may have as its email, in lower case
	 */
	private boolean inUse(String username, String email) {
		return !users.findIdsByUsernameOrEmail(username, email).isEmpty();
	}

}
