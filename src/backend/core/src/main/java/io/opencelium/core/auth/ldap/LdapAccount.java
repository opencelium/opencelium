package io.opencelium.core.auth.ldap;

record LdapAccount(String dn, String username, String email) {

	@Override
	public String toString() {
		return "LdapAccount[dn=****, username=" + username + ", email=****]";
	}

}
