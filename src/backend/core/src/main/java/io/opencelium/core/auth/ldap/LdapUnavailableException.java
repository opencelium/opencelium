package io.opencelium.core.auth.ldap;

import org.springframework.security.authentication.AuthenticationServiceException;

/**
 * The refusal of an LDAP login that no LDAP server answers. It is not the refusal of a wrong name or password,
 * because the same login can succeed when an LDAP server answers again. The message is fixed: it names no server URL.
 */
public final class LdapUnavailableException extends AuthenticationServiceException {

	LdapUnavailableException() {
		super("No LDAP server answered the LDAP login.");
	}

}
