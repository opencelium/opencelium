package io.opencelium.core.auth.ldap;

/**
 * The result of a search for the LDAP account of a username at the server URLs of an LDAP configuration. A result
 * holds no message and no cause of the LDAP library, because these can hold the DN or the address of a server.
 */
sealed interface SearchResult {

	/** Exactly 1 LDAP account matches the user search filter for the username. */
	record Found(LdapAccount account) implements SearchResult {

	}

	/** No LDAP account, or more than 1, matches the user search filter for the username. */
	record NoAccount() implements SearchResult {

	}

	/**
	 * The LDAP configuration does not fit the LDAP directory: an LDAP server refused the bind of the bind DN or answered
	 * the search with an error result, or the search base is not a DN, or the user search filter is not a filter.
	 */
	record Refused() implements SearchResult {

	}

	/** No server URL gave an LDAP answer within the timeout. */
	record NoServer() implements SearchResult {

	}

}
