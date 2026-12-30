package io.opencelium.core.trigger.schedule;

import java.time.Instant;

public record SkippedStart(Instant at, Reason reason) {

	public enum Reason {

		RUN_SKIPPED,

		TOO_MANY_WAITING

	}

}
