package io.opencelium.core.user;

public interface LdapUserService {

	/**
	 * Only after the LDAP server accepted the bind of the LDAP account: the call makes a user for an account that has
	 * none, and checks no password.
	 */
	LdapUser findOrCreateByLdapLink(LdapIdentity identity);

	LdapUser findOrCreateByLdapLink(LdapIdentity identity, MappedRoles roles);

}
