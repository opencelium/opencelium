package io.opencelium.core.monitoring;

import java.util.Objects;

/**
 * Who started a run.
 *
 * @param kind     the kind of the sender, for example {@code user} for an OpenCelium user
 * @param username the username of the OpenCelium user at the time of the start; it stays after a delete of the
 *                 OpenCelium user
 */
public record StartedBy(String kind, String username) {

	private static final String USER = "user";

	public StartedBy {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(username, "username");
	}

	/** @param username the current username of the OpenCelium user who starts the workflow */
	public static StartedBy user(String username) {
		return new StartedBy(USER, username);
	}

	/** Without the username: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "StartedBy[kind=" + kind + "]";
	}

}
