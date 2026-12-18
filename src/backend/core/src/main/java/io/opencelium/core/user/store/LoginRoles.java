package io.opencelium.core.user.store;

import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.user.MappedRoles;

/**
 * Sets the roles of an OpenCelium user from the role mapping of its login: the roles of a new user, and the write of
 * the roles of a user that exists. It applies the last admin rule and writes the log lines. The 2 login services of the
 * store use it. A line names the user ID and the roles, and no group: no group reaches the store.
 * <ul>
 * <li>A user with a password keeps its roles, and the store writes nothing and no line for it.</li>
 * <li>A user without a password gets the mapped roles, and each other role is removed. When the roles are different from
 * the stored roles as a set, the store writes 1 line at the level INFO with the user ID and the new roles.</li>
 * <li>When the person has no group, the store writes 1 warning with the user ID: the person gets only {@code MEMBER},
 * because the LDAP directory or the IdP gave no group, and a change of the groups there can be the cause.</li>
 * <li>The last admin rule: when the write would leave the tenant without an unlocked admin, the store writes the old
 * roles back and writes 1 warning with the user ID, and the user keeps its roles.</li>
 * </ul>
 */
@Service
class LoginRoles {

	private static final Log log = LogFactory.getLog(LoginRoles.class);

	private final UserRepository users;

	private final ManagedUsers managedUsers;

	LoginRoles(UserRepository users, ManagedUsers managedUsers) {
		this.users = users;
		this.managedUsers = managedUsers;
	}

	/**
	 * The roles of a new user: the mapped roles, or {@code MEMBER} without role mapping.
	 *
	 * @param mapped the roles of the role mapping, or {@code null} for a login without role mapping
	 */
	static Set<String> rolesOfNewUser(MappedRoles mapped) {
		return mapped == null ? Set.of(Roles.MEMBER) : mapped.roles();
	}

	/**
	 * Writes the lines for a user that the login just made with the roles of {@link #rolesOfNewUser}: 1 line with the
	 * roles when they are not only {@code MEMBER}, and the warning for a person without a group.
	 *
	 * @param mapped the roles of the role mapping, or {@code null} for a login without role mapping
	 */
	void logNewUser(UserDocument user, MappedRoles mapped) {
		if (mapped == null) {
			return;
		}
		if (!mapped.roles().equals(Set.of(Roles.MEMBER))) {
			logChange(user.id(), mapped.roles());
		}
		warnWhenNoGroup(user.id(), mapped);
	}

	/**
	 * Sets the roles of a user that exists, in 1 conditional update, with the last admin rule.
	 *
	 * @param user   the user that the lookup found, for the login
	 * @param mapped the roles of the role mapping, or {@code null} for a login without role mapping
	 * @return the user with the roles that it has after the login; nothing when the user was deleted since the lookup, so
	 *         that the caller looks up again
	 */
	Optional<UserDocument> applyTo(UserDocument user, MappedRoles mapped) {
		if (mapped == null || user.passwordHash() != null) {
			return Optional.of(user);
		}
		Optional<UserDocument> written = users.replaceRolesOfUserWithoutPassword(user.id(), mapped.roles());
		if (written.isEmpty()) {
			// The user was deleted since the lookup, or got a password since the lookup and keeps its roles.
			return users.findById(user.id());
		}
		UserDocument before = written.get();
		var change = new UserChange(false, null, mapped.roles(), null);
		if (managedUsers.undoWhenLastAdminLeft(before, change,
				"The role mapping of the login of the OpenCelium user " + before.id())) {
			return users.findById(user.id());
		}
		if (!before.roles().equals(mapped.roles())) {
			logChange(before.id(), mapped.roles());
		}
		warnWhenNoGroup(before.id(), mapped);
		return Optional.of(before.changedBy(change));
	}

	private static void logChange(String userId, Set<String> roles) {
		log.info("The login set the roles of the OpenCelium user " + userId + " to " + new TreeSet<>(roles) + ".");
	}

	private static void warnWhenNoGroup(String userId, MappedRoles mapped) {
		if (mapped.noGroup()) {
			log.warn("The login of the OpenCelium user " + userId + " gave no group, so the OpenCelium user has only the"
					+ " role MEMBER. Check the group search of the LDAP configuration or the group claim of the OIDC"
					+ " provider.");
		}
	}

}
