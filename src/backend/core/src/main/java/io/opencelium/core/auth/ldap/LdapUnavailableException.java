package io.opencelium.core.auth.ldap;

import org.springframework.security.authentication.AuthenticationServiceException;

public final class LdapUnavailableException extends AuthenticationServiceException {

	LdapUnavailableException() {
		super("No LDAP server answered the LDAP login.");
	}

}
