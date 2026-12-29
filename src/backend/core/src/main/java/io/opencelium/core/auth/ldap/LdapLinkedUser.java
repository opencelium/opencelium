package io.opencelium.core.auth.ldap;

import io.opencelium.core.user.LdapUser;

/**
 * The OpenCelium user with an LDAP link that the name of a login found. The selection of the login strategy gives it
 * to the LDAP login strategy as the details of the attempt: the LDAP login strategy binds only with the DN of the link,
 * at the LDAP configuration of the directory ID of the link, and a correct LDAP password logs in this user without a
 * second read of it.
 */
public record LdapLinkedUser(String directoryId, String dn, LdapUser user) {

	/** Without the DN: a DN names a person. */
	@Override
	public String toString() {
		return "LdapLinkedUser[directoryId=" + directoryId + ", dn=****, user=" + user + "]";
	}

}
