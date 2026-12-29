package io.opencelium.core.auth.ldap;

import org.springframework.security.core.AuthenticationException;

public final class LdapUsernameTakenException extends AuthenticationException {

	LdapUsernameTakenException() {
		super("Another OpenCelium user has the username of the LDAP account as its username or its email.");
	}

}
