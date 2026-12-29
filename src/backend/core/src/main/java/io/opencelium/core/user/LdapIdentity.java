package io.opencelium.core.user;

import java.util.Objects;

public record LdapIdentity(String directoryId, String dn, String username, String email) {

	public LdapIdentity {
		// A query with null also finds a stored LDAP link without a directory ID.
		Objects.requireNonNull(directoryId, "directoryId");
	}

	@Override
	public String toString() {
		return "LdapIdentity[directoryId=" + directoryId + ", dn=****, username=" + username + ", email=****]";
	}

}
