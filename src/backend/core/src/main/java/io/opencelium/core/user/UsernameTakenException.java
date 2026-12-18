package io.opencelium.core.user;

/**
 * An LDAP login must make a new OpenCelium user with the username of its LDAP account, and another OpenCelium user of
 * the tenant has that username, or has it as its email: core makes no user, so the login name stays with its owner. A
 * login reads a name as a username before it reads it as an email, so a new username that is the email of another
 * user would take the login of that user by email. The message holds no value of the user and no value of the LDAP
 * account, so a log line with it holds no personal data.
 */
public final class UsernameTakenException extends RuntimeException {

	public UsernameTakenException() {
		super("Another OpenCelium user has the username of the LDAP account as its username or its email.");
	}

}
