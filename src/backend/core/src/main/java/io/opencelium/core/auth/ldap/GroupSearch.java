package io.opencelium.core.auth.ldap;

/**
 * The search for the groups of an LDAP account, from the LDAP configuration.
 *
 * @param base   the group search base: the search finds a group below it
 * @param filter the group search filter, with {@code {0}} for the DN of the LDAP account
 */
record GroupSearch(String base, String filter) {

}
