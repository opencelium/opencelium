package io.opencelium.core.auth.ldap;

import org.springframework.security.authentication.AuthenticationServiceException;

/**
 * The refusal of an LDAP login that got no place, because other LDAP logins still wait for the LDAP servers. It is not
 * the refusal of a wrong name or password, because core sent no request for the login, and the same login can succeed
 * later.
 */
public final class LdapBusyException extends AuthenticationServiceException {

	LdapBusyException() {
		super("The LDAP login got no place.");
	}

}
