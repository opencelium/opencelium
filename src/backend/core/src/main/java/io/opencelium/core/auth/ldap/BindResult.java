package io.opencelium.core.auth.ldap;

/**
 * The result of an LDAP bind at the server URLs of an LDAP configuration. A result holds no message and no cause of
 * the LDAP library, because these can hold the DN or the address of a server.
 */
sealed interface BindResult {

	/** An LDAP server accepted the DN and the password. */
	record Bound() implements BindResult {

	}

	/** An LDAP server answered the bind with a result code other than success, for example invalid credentials. */
	record Refused() implements BindResult {

	}

	/**
	 * No server URL gave an LDAP answer: no connection, a TLS handshake that failed or never ended, or no answer within
	 * the timeout.
	 */
	record NoServer() implements BindResult {

	}

}
