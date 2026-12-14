package io.opencelium.core.user;

/**
 * The LDAP account of a correct LDAP login: the values that core uses to find or make its OpenCelium user.
 *
 * @param directoryId the ID of the LDAP configuration whose LDAP directory holds the LDAP account
 * @param dn          the DN of the LDAP account
 * @param username    the value of the username attribute of the LDAP account
 * @param email       the value of the email attribute of the LDAP account, or {@code null} when it has none
 */
public record LdapIdentity(String directoryId, String dn, String username, String email) {

	/** Without the DN and the email: they name a person. */
	@Override
	public String toString() {
		return "LdapIdentity[directoryId=" + directoryId + ", dn=****, username=" + username + ", email=****]";
	}

}
