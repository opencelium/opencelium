package io.opencelium.core.auth.ldap;

sealed interface BindResult {

	record Bound() implements BindResult {

	}

	record Refused() implements BindResult {

	}

	record NoServer() implements BindResult {

	}

}
