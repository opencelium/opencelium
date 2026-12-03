package io.opencelium.core.user;

/**
 * An LDAP login must make a new OpenCelium user with the username of its LDAP account, and another OpenCelium user of
 * the tenant has that username: core makes no user, so the username stays with its owner. The message holds no value
 * of the user and no value of the LDAP account, so a log line with it holds no personal data.
 */
public final class UsernameTakenException extends RuntimeException {

	UsernameTakenException() {
		super("Another OpenCelium user has the username of the LDAP account.");
	}

}
