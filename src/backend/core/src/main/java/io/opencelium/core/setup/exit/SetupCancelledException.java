package io.opencelium.core.setup.exit;

public final class SetupCancelledException extends RuntimeException {

	public static final String MESSAGE = "Setup cancelled. Nothing was written.";

	public SetupCancelledException() {
		super(MESSAGE);
	}

}
