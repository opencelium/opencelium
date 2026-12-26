package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

/**
 * The stop of a run by an OpenCelium user. The run record keeps only the first one, also when the run ends without a
 * change by it.
 *
 * @param username    the username of the OpenCelium user at the time of the stop; it stays after a delete of the
 *                    OpenCelium user
 * @param requestedAt the time of the stop
 */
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
