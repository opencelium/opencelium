package io.opencelium.startup.setup.exit;

public final class SetupCancelledException extends RuntimeException {

	public static final String MESSAGE = "Setup cancelled. Nothing was written.";

	public SetupCancelledException() {
		this(MESSAGE);
	}

	public SetupCancelledException(String message) {
		super(message);
	}

}
