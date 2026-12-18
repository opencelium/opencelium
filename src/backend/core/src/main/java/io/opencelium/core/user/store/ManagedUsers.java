package io.opencelium.core.user.store;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The entry of the store part for the other parts of the user feature, the admin part and the directory part. It gives
 * the admin part the data of each OpenCelium user of the current tenant as {@link ManagedUser}, makes a local OpenCelium
 * user, and changes the email, the roles and the lock state of an OpenCelium user under the last admin rule. It gives the
 * directory part the user ID and the username of each OpenCelium user as {@link NamedUser} and nothing else of a user.
 * It gives a part no password hash, no link of an IdP or of an LDAP directory, and no stored type. Another feature
 * cannot use it, because the sub-package of this class has no name for other features.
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

	ManagedUsers(UserRepository users, CurrentTenant currentTenant, Clock clock) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.clock = clock;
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
	 * would take the login of that user by email. The comparison with a username respects upper case and lower case, and
	 * the comparison with an email does not. A username in use is reported before an email in use.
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
			if (email != null && inUse(email, email)) {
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
	 * field writes nothing and gives the user as it is.
	 * <p>
	 * The new email must not be the email of another user in any letter case, and not the username of another user: the
	 * same rule as the make. The email or the username of the changed user itself is no reason to refuse. A change that
	 * the check let pass can still meet an index that refuses the email, because another write took it after the check.
	 * The result is then the email in use, and no error of the index leaves here, because that error holds the value.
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
		if (change.email() != null) {
			Optional<UserDocument> stored = users.findById(id);
			if (stored.isEmpty()) {
				return new UserChangeResult.NotFound();
			}
			// The user ID of the stored user: the text of the caller can be the same ID in another letter case.
			if (heldByAnotherUser(stored.get().id(), change.email())) {
				return new UserChangeResult.EmailTaken();
			}
		}
		Optional<UserDocument> written;
		try {
			written = users.changeFields(id, change);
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
		UserDocument after = before.changedBy(change);
		if (isUnlockedAdmin(before) && !isUnlockedAdmin(after) && users.countUnlockedWithRole(Roles.ADMIN) == 0) {
			log.warn("The change of the OpenCelium user " + before.id() + " would leave the tenant without an unlocked"
					+ " admin. The store " + undo(change, before) + ".");
			return new UserChangeResult.LastAdmin();
		}
		return new UserChangeResult.Changed(ManagedUser.of(after));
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
	 * @param userId the user ID of the user that gets the email, as the stored user has it
	 * @param email  the email in lower case
	 * @return whether a user other than this one has the text as its email, or as its username
	 */
	private boolean heldByAnotherUser(String userId, String email) {
		return users.findIdsByUsernameOrEmail(email, email).stream().anyMatch(holder -> !holder.equals(userId));
	}

	private static boolean isUnlockedAdmin(UserDocument user) {
		return !user.locked() && user.roles().contains(Roles.ADMIN);
	}

	/**
	 * @param username the text that no user may have as its username
	 * @param email    the text that no user may have as its email, in lower case
	 */
	private boolean inUse(String username, String email) {
		return !users.findIdsByUsernameOrEmail(username, email).isEmpty();
	}

}
