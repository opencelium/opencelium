package io.opencelium.core.user.store;

import java.time.Clock;
import java.util.List;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The entry of the store part for the other parts of the user feature, the admin part and the directory part. It gives
 * the admin part the data of each OpenCelium user of the current tenant as {@link ManagedUser} and makes a local
 * OpenCelium user. It gives the directory part the user ID and the username of each OpenCelium user as
 * {@link NamedUser} and nothing else of a user. It gives a part no password hash, no link of an IdP or of an LDAP
 * directory, and no stored type. Another feature cannot use it, because the sub-package of this class has no name for
 * other features.
 */
@Service
public final class ManagedUsers {

	/**
	 * How often the make reads the users again when an index refused the new user, because another make took the
	 * username or the email after the read.
	 */
	private static final int MAKE_ATTEMPTS = 3;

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
	 * @param username the text that no user may have as its username
	 * @param email    the text that no user may have as its email, in lower case
	 */
	private boolean inUse(String username, String email) {
		return !users.findIdsByUsernameOrEmail(username, email).isEmpty();
	}

}
