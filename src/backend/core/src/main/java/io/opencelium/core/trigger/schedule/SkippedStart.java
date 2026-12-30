package io.opencelium.core.trigger.schedule;

import java.time.Instant;

public record SkippedStart(Instant at, Reason reason) {

	public enum Reason {

		RUN_SKIPPED("run-skipped"),

		TOO_MANY_WAITING("too-many-waiting");

		private final String code;

		Reason(String code) {
			this.code = code;
		}

		/// The database and the REST API have this text.
		String code() {
			return code;
		}

	}

}
