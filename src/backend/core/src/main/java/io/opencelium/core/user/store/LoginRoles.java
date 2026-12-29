package io.opencelium.core.user.store;

import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.user.MappedRoles;

@Service
class LoginRoles {

	private static final Log log = LogFactory.getLog(LoginRoles.class);

	private final UserRepository users;

	private final ManagedUsers managedUsers;

	LoginRoles(UserRepository users, ManagedUsers managedUsers) {
		this.users = users;
		this.managedUsers = managedUsers;
	}

	static Set<String> rolesOfNewUser(MappedRoles mapped) {
		return mapped == null ? Set.of(Roles.MEMBER) : mapped.roles();
	}

	void logNewUser(UserDocument user, MappedRoles mapped) {
		if (mapped == null) {
			return;
		}
		if (!mapped.roles().equals(Set.of(Roles.MEMBER))) {
			logChange(user.id(), mapped.roles());
		}
		warnWhenNoGroup(user.id(), mapped);
	}

	Optional<UserDocument> applyTo(UserDocument user, MappedRoles mapped) {
		if (mapped == null || user.passwordHash() != null) {
			return Optional.of(user);
		}
		Optional<UserDocument> written = users.replaceRolesOfUserWithoutPassword(user.id(), mapped.roles());
		if (written.isEmpty()) {
			// The user was deleted since the lookup, or it got a password since then and keeps its roles.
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
