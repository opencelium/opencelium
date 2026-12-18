package io.opencelium.core.auth.rolemap;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * The role map of an LDAP configuration or of an OIDC provider: pairs of a group and a role. It gives the roles of a
 * person from the groups of the person. The LDAP login and the OIDC login share it, and each gives its own comparison
 * of 2 groups.
 *
 * @param items the pairs of the role map, in the order of the setting
 */
public record RoleMap(List<Item> items) {

	/**
	 * The roles of a person from its groups: the role of each item whose group is a group of the person. A person
	 * without a mapped group, also a person without a group, gets only the role {@code MEMBER}.
	 *
	 * @param groups    the groups of the person
	 * @param sameGroup tells whether a group of the person, the first argument, and the group of an item, the second
	 *                  argument, are the same group
	 * @return the roles of the person, never empty
	 */
	public Set<String> rolesOf(Collection<String> groups, BiPredicate<String, String> sameGroup) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * 1 pair of the role map.
	 *
	 * @param group the group of the LDAP directory or of the IdP
	 * @param role  the role that the group gives, {@code ADMIN} or {@code MEMBER}
	 */
	public record Item(String group, String role) {

	}

}
