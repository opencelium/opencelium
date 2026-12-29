package io.opencelium.core.auth.ldap;

import org.springframework.security.authentication.AuthenticationServiceException;

public final class LdapBusyException extends AuthenticationServiceException {

	LdapBusyException() {
		super("The LDAP login got no place.");
	}

}
