package io.opencelium.core.auth.ldap;

/**
 * The search for the LDAP account of a username, from the LDAP configuration.
 *
 * @param base              the user search base: the search finds an LDAP account below it
 * @param filter            the user search filter, with {@code {0}} for the username
 * @param usernameAttribute the attribute of an LDAP account that holds its username
 * @param emailAttribute    the attribute of an LDAP account that holds its email
 */
record AccountSearch(String base, String filter, String usernameAttribute, String emailAttribute) {

}
