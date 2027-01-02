package io.opencelium.execution.heartbeat;

/// The message can go into the application log, so it must show no content of the file.
public final class HeartbeatNumberException extends RuntimeException {

	HeartbeatNumberException(String message) {
		super(message);
	}

}
