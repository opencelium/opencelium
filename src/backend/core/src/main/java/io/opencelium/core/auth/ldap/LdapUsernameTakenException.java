package io.opencelium.core.auth.ldap;

import org.springframework.security.core.AuthenticationException;

/**
 * The refusal of a correct LDAP login whose new OpenCelium user would get a username that another OpenCelium user
 * has as its username or its email: core makes no user and starts no session. It is an authentication error, so that
 * it passes the authentication manager as a refusal of the login and not as a failure of core. The message is fixed:
 * it names no username and no value of the LDAP account.
 */
public final class LdapUsernameTakenException extends AuthenticationException {

	LdapUsernameTakenException() {
		super("Another OpenCelium user has the username of the LDAP account as its username or its email.");
	}

}
