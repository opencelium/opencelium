package io.opencelium.execution.secrets;

import org.jspecify.annotations.Nullable;

/// The message and the cause can go into the application log, so they must show no part of a key.
public final class WorkerKeyFileException extends RuntimeException {

	WorkerKeyFileException(String message, @Nullable Throwable cause) {
		super(message, cause);
	}

}
