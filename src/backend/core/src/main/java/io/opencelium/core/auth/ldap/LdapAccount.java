package io.opencelium.core.auth.ldap;

/**
 * The LDAP account that a search found.
 *
 * @param dn       the DN of the LDAP account
 * @param username the value of the username attribute
 * @param email    the value of the email attribute, or {@code null} when the LDAP account has none
 */
record LdapAccount(String dn, String username, String email) {

}
