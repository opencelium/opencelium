package io.opencelium.core.user;

import java.util.Set;

import io.opencelium.core.authz.Roles;

/**
 * A session must take the roles of the user that the login operation gives, and not these: a user with a password and
 * the last unlocked admin keep their roles. No group is here, because a group can name a person.
 */
public record MappedRoles(Set<String> roles, boolean noGroup) {

	public MappedRoles {
		roles = Set.copyOf(roles);
		if (roles.isEmpty() || !Roles.ALL.containsAll(roles)) {
			throw new IllegalArgumentException("The mapped roles are at least 1 role of ADMIN and MEMBER.");
		}
	}

}
