package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Objects;

public sealed interface StartedBy {

	/** The database, the REST API and the job message have this text. */
	String kind();

	/** Only with {@code true}, a run needs a sender for its turn, and core then examines the lock of this sender. */
	boolean hasSender();

	/** Only with {@code true}, a run needs start data for its turn. */
	boolean hasStartData();

	static StartedBy user(String username) {
		return new User(username);
	}

	static StartedBy schedule(String schedule, String name, Instant dueAt) {
		return new Schedule(schedule, name, dueAt);
	}

	static StartedBy webhook(String webhook, String name) {
		return new Webhook(webhook, name);
	}

	record User(String username) implements StartedBy {

		static final String KIND = "user";

		public User {
			Objects.requireNonNull(username, "username");
		}

		@Override
		public String kind() {
			return KIND;
		}

		@Override
		public boolean hasSender() {
			return true;
		}

		@Override
		public boolean hasStartData() {
			return false;
		}

		/** Without the username: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "User[]";
		}

	}

	record Schedule(String schedule, String name, Instant dueAt) implements StartedBy {

		public static final String KIND = "schedule";

		public Schedule {
			Objects.requireNonNull(schedule, "schedule");
			Objects.requireNonNull(name, "name");
			Objects.requireNonNull(dueAt, "dueAt");
		}

		@Override
		public String kind() {
			return KIND;
		}

		@Override
		public boolean hasSender() {
			return false;
		}

		@Override
		public boolean hasStartData() {
			return false;
		}

		/** Without the name, the same as for the username. */
		@Override
		public String toString() {
			return "Schedule[schedule=" + schedule + ", dueAt=" + dueAt + "]";
		}

	}

	record Webhook(String webhook, String name) implements StartedBy {

		public static final String KIND = "webhook";

		public Webhook {
			Objects.requireNonNull(webhook, "webhook");
			Objects.requireNonNull(name, "name");
		}

		@Override
		public String kind() {
			return KIND;
		}

		@Override
		public boolean hasSender() {
			return false;
		}

		@Override
		public boolean hasStartData() {
			return true;
		}

		/** Without the name, the same as for the username. */
		@Override
		public String toString() {
			return "Webhook[webhook=" + webhook + "]";
		}

	}

}
