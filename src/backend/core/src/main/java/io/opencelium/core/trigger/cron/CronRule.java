package io.opencelium.core.trigger.cron;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

public final class CronRule {

	private CronRule() {
	}

	/// Also empty for a correct form without a time in the 10 years after `now`, for example February 30.
	public static Optional<CronRule> parse(String text, ZoneId zone, Instant now) {
		throw new UnsupportedOperationException();
	}

	/// Only the times after the moment and at most 10 years after it, so the list can have fewer times than `most`.
	public List<Instant> nextTimes(Instant after, int most) {
		throw new UnsupportedOperationException();
	}

}
