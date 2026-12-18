package io.opencelium.core.user;

/**
 * The OpenCelium user that an OIDC login or an LDAP login finds is locked, so core starts no session for it. The
 * message holds no value of the user, no claim of the ID token and no value of the LDAP account, so a log line with it
 * holds no personal data.
 */
public final class UserLockedException extends RuntimeException {

	public UserLockedException() {
		super("The OpenCelium user of the login is locked.");
	}

}
