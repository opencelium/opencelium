package io.opencelium.core.auth.ldap;

import io.opencelium.core.user.LdapUser;

public record LdapLinkedUser(String directoryId, String dn, LdapUser user) {

	@Override
	public String toString() {
		return "LdapLinkedUser[directoryId=" + directoryId + ", dn=****, user=" + user + "]";
	}

}
