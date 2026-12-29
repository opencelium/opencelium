package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

public record StartedBy(String kind, String username) {

	private static final String USER = "user";

	public StartedBy {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(username, "username");
	}

	public static StartedBy user(String username) {
		return new StartedBy(USER, username);
	}

	public static StartedBy schedule(String schedule, String name, Instant dueAt) {
		throw new UnsupportedOperationException();
	}

	/** Without the username: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "StartedBy[kind=" + kind + "]";
	}

}
