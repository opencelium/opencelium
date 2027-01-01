package io.opencelium.core.monitoring;

import java.time.Duration;
import java.time.Instant;

import org.springframework.data.mongodb.core.query.Criteria;

import static org.springframework.data.mongodb.core.query.Criteria.where;

final class SignOfLife {

	/**
	 * Without a write, the process stops a started run 4 minutes and 31 seconds after the last sign of life or earlier:
	 * {@link #INTERVAL}, {@link #LONGEST_TIME_OUT_OF_DATE} and 1 round of the watch. The rest of the time is for a
	 * reading core instance whose clock is ahead.
	 */
	private static final Duration LIMIT = Duration.ofMinutes(6);

	static final Duration INTERVAL = Duration.ofSeconds(30);

	static final Duration LONGEST_TIME_OUT_OF_DATE = Duration.ofMinutes(4);

	private SignOfLife() {
	}

	static Instant lastOf(RunDocument run) {
		return run.signOfLife() == null ? run.startedAt() : run.signOfLife();
	}

	static boolean isLost(RunDocument run, Instant now) {
		return isLostSince(lastOf(run), now);
	}

	static boolean isLostSince(Instant last, Instant now) {
		return !last.isAfter(now.minus(LIMIT));
	}

	static Criteria isNotLost(Instant now) {
		Instant limit = now.minus(LIMIT);
		return new Criteria().orOperator(where(RunDocument.SIGN_OF_LIFE).gt(limit),
				where(RunDocument.SIGN_OF_LIFE).is(null).and(RunDocument.STARTED_AT).gt(limit));
	}

	/**
	 * The exact opposite of {@link #isNotLost}, so that it also matches a run record whose times are missing or have a
	 * wrong type: no comparison with a time matches such a value.
	 */
	static Criteria isLost(Instant now) {
		return new Criteria().norOperator(isNotLost(now));
	}

}
