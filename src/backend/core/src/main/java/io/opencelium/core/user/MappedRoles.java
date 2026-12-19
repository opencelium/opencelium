package io.opencelium.core.user;

import java.util.Set;

import io.opencelium.core.authz.Roles;

/**
 * The roles that role mapping gives to the person of a login, as the login strategy calculated them from the groups of
 * the person. The user feature sets them as the roles of the OpenCelium user. The value holds no group: a group names a
 * person, and no group leaves the login strategy.
 *
 * @param roles   the roles of the person; at least 1, each {@code ADMIN} or {@code MEMBER}. A person without a mapped
 *                group has only {@code MEMBER}.
 * @param noGroup {@code true} when the person has no group at all, so that the LDAP directory or the IdP gave none,
 *                and the roles are only {@code MEMBER} because of that. The user feature writes a warning for it.
 * @throws IllegalArgumentException when {@code roles} is empty or has a role that core does not have
 */
public record MappedRoles(Set<String> roles, boolean noGroup) {

	public MappedRoles {
		roles = Set.copyOf(roles);
		if (roles.isEmpty() || !Roles.ALL.containsAll(roles)) {
			throw new IllegalArgumentException("The mapped roles are at least 1 role of ADMIN and MEMBER.");
		}
	}

}
