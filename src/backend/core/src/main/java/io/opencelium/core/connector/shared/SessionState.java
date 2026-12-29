package io.opencelium.core.connector.shared;

import java.time.Instant;
import java.util.Objects;

public record SessionState(SessionStatus status, Instant expiresAt) {

	public static final SessionState NONE = new SessionState(SessionStatus.NONE, null);

	public SessionState {
		Objects.requireNonNull(status, "status");
		if ((status == SessionStatus.ACTIVE) != (expiresAt != null)) {
			throw new IllegalArgumentException("Only an active connector session has the end of a lifetime.");
		}
	}

	public static SessionState active(Instant expiresAt) {
		return new SessionState(SessionStatus.ACTIVE, Objects.requireNonNull(expiresAt, "expiresAt"));
	}

}
