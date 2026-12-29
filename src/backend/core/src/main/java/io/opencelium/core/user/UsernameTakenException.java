package io.opencelium.core.user;

public final class UsernameTakenException extends RuntimeException {

	/** Without the username: it can be an email, and a message can go to the log. */
	public UsernameTakenException() {
		super("Another OpenCelium user has the username of the LDAP account as its username or its email.");
	}

}
