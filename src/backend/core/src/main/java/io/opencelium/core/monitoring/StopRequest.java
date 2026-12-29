package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

public record StopRequest(String username, Instant requestedAt) {

	public StopRequest {
		Objects.requireNonNull(username, "username");
		Objects.requireNonNull(requestedAt, "requestedAt");
	}

	/** Without the username: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "StopRequest[requestedAt=" + requestedAt + "]";
	}

}
