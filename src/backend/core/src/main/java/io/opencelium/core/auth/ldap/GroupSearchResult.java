package io.opencelium.core.auth.ldap;

import java.util.List;

/**
 * The result of a search for the groups of an LDAP account at the server URLs of an LDAP configuration. A result holds
 * no message and no cause of the LDAP library, because these can hold the DN or the address of a server.
 */
sealed interface GroupSearchResult {

	/**
	 * An LDAP server answered the search.
	 *
	 * @param dns the DN of each group that the search found; empty when it found none
	 */
	record Groups(List<String> dns) implements GroupSearchResult {

	}

	/**
	 * An LDAP server refused the bind of the bind DN or answered the search with an error result, or the group search
	 * base is not a DN, or the group search filter is not a filter.
	 */
	record Refused() implements GroupSearchResult {

	}

	/** No server URL gave an LDAP answer within the timeout or within the total wait. */
	record NoServer() implements GroupSearchResult {

	}

}
