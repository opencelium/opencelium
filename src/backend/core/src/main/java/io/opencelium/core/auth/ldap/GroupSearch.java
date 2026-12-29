package io.opencelium.core.auth.ldap;

/** The search for the groups of an LDAP account, from the LDAP configuration. */
record GroupSearch(String base, String filter) {

	/** The part of the group search filter that the encoded DN of the LDAP account replaces. */
	static final String ACCOUNT_DN_PLACEHOLDER = "{0}";

}
