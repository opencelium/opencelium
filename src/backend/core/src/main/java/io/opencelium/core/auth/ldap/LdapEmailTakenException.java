package io.opencelium.core.auth.ldap;

import org.springframework.security.core.AuthenticationException;

public final class LdapEmailTakenException extends AuthenticationException {

	LdapEmailTakenException() {
		super("Another OpenCelium user has the email of the LDAP account.");
	}

}
