package io.opencelium.core.setup.files;

/** The setup prints the message on standard error, so it must never hold a secret. */
public final class SetupActionException extends RuntimeException {

	public SetupActionException(String message) {
		super(message);
	}

}
