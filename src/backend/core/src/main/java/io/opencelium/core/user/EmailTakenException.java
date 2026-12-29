package io.opencelium.core.user;

public final class EmailTakenException extends RuntimeException {

	/** Without the email: it names a person, and a message can go to the log. */
	public EmailTakenException() {
		super("Another OpenCelium user has the email of the new OpenCelium user of the login.");
	}

}
