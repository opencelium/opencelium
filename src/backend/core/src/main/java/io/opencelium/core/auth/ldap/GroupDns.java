package io.opencelium.core.auth.ldap;

/**
 * The comparison of the DN of a group that the group search finds with the DN of a group of the role map. 2 DNs are
 * the same group when they name the same entry, so upper case and lower case, the whitespace around a comma, the form
 * of an escaped character and the order of the values of a multi-valued RDN make no difference.
 */
final class GroupDns {

	private GroupDns() {
	}

	/**
	 * Whether the 2 DNs name the same entry. A text that is not a DN names no entry, so it is the same group as no
	 * other text; the comparison throws no exception for it.
	 *
	 * @param groupDn  the DN of a group that the group search found
	 * @param mappedDn the DN of a group of the role map
	 * @return {@code true} when both texts are DNs of the same entry
	 */
	static boolean sameGroup(String groupDn, String mappedDn) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
