package io.opencelium.execution.state;

/// The message can go into the application log, so it must show no content of the file.
public final class WorkingFileException extends RuntimeException {

	public WorkingFileException(String message) {
		super(message);
	}

	public WorkingFileException(String message, Throwable cause) {
		super(message, cause);
	}

}
