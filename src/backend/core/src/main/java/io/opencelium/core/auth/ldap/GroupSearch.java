package io.opencelium.core.auth.ldap;

record GroupSearch(String base, String filter) {

	static final String ACCOUNT_DN_PLACEHOLDER = "{0}";

}
