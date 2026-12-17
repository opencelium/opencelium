package io.opencelium.core.connector.shared;

import java.time.Instant;
import java.util.Objects;

/**
 * The connector session of a connector in the form of the read of the connector: whether the connector keeps a valid
 * value of a step item, and when the first of these values ends. It holds no value.
 *
 * @param status    the status of the connector session
 * @param expiresAt the first end of the lifetime among the valid kept values; {@code null} for the status
 *                  {@link SessionStatus#NONE}
 */
public record SessionState(SessionStatus status, Instant expiresAt) {

	/** The connector session of a connector without a valid kept value. */
	public static final SessionState NONE = new SessionState(SessionStatus.NONE, null);

	public SessionState {
		Objects.requireNonNull(status, "status");
		if ((status == SessionStatus.ACTIVE) != (expiresAt != null)) {
			throw new IllegalArgumentException("Only an active connector session has the end of a lifetime.");
		}
	}

	/**
	 * @param expiresAt the first end of the lifetime among the valid kept values
	 * @return the active connector session
	 */
	public static SessionState active(Instant expiresAt) {
		return new SessionState(SessionStatus.ACTIVE, Objects.requireNonNull(expiresAt, "expiresAt"));
	}

}
