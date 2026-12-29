package io.opencelium.core.auth.ldap;

sealed interface SearchResult {

	record Found(LdapAccount account) implements SearchResult {

	}

	record NoAccount() implements SearchResult {

	}

	record Refused() implements SearchResult {

	}

	record NoServer() implements SearchResult {

	}

}
