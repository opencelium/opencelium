package io.opencelium.execution.state;

import java.sql.SQLException;

/// The message can go into the application log, so it must show no content of the file.
public final class WorkingFileException extends RuntimeException {

	public WorkingFileException(String message) {
		super(message);
	}

	public WorkingFileException(String message, Throwable cause) {
		super(message, cause);
	}

	/// `true` when SQLite refused the work, for example on a full disk, and `false` after the close.
	public boolean isRefusedWrite() {
		return getCause() instanceof SQLException;
	}

	/// `true` when the file gave a value that the engine cannot read, for example an unknown state of a step. SQLite
	/// reports missing memory as its own failure, so this is `false` for it.
	public boolean isDamage() {
		return getCause() instanceof RuntimeException;
	}

}
