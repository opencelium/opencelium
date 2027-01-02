package io.opencelium.core.monitoring.record;

import java.time.Duration;
import java.time.Instant;

import org.springframework.data.mongodb.core.query.Criteria;

import static org.springframework.data.mongodb.core.query.Criteria.where;

final class SignOfLife {

	/** For a run record of an older version of core, which has no end of the longest downtime. */
	private static final Duration DOWNTIME_WITHOUT_AN_END = Duration.ofMinutes(6);

	static final Duration INTERVAL = Duration.ofSeconds(30);

	/** A run with a stop does not wait for its process, because it would hold its workflow all this time. */
	private static final Duration DOWNTIME_OF_A_STOPPED_RUN = Duration.ofMinutes(5);

	/**
	 * So long before the end of the longest downtime, the process stops a run whose run record takes no write, so that no
	 * request goes out for a failed run. The time is also for a reading core instance whose clock is ahead.
	 */
	static final Duration TIME_BEFORE_THE_END_OF_THE_DOWNTIME = Duration.ofMinutes(5);

	private SignOfLife() {
	}

	static Instant lastOf(RunDocument run) {
		return run.signOfLife() == null ? run.startedAt() : run.signOfLife();
	}

	static Duration longestDowntimeOf(RunDocument run) {
		return run.longestDowntimeEnd() == null ? DOWNTIME_WITHOUT_AN_END
				: Duration.between(lastOf(run), run.longestDowntimeEnd());
	}

	static boolean isStopped(RunDocument run, Instant now) {
		return run.stop() != null && lastOf(run).isBefore(now.minus(DOWNTIME_OF_A_STOPPED_RUN));
	}

	static boolean isDowntimeOver(RunDocument run, Instant now) {
		return run.longestDowntimeEnd() == null ? !lastOf(run).isAfter(now.minus(DOWNTIME_WITHOUT_AN_END))
				: !run.longestDowntimeEnd().isAfter(now);
	}

	/** The opposite of {@link #isStopped} and {@link #isDowntimeOver} together. */
	static Criteria isNotLost(Instant now) {
		Criteria inItsDowntime = new Criteria().orOperator(where(RunDocument.LONGEST_DOWNTIME_END).gt(now),
				where(RunDocument.LONGEST_DOWNTIME_END).is(null)
					.andOperator(isAfter(now.minus(DOWNTIME_WITHOUT_AN_END))));
		Criteria notStopped = new Criteria().orOperator(where(RunDocument.STOP).is(null),
				isNotBefore(now.minus(DOWNTIME_OF_A_STOPPED_RUN)));
		return new Criteria().andOperator(inItsDowntime, notStopped);
	}

	/**
	 * The exact opposite of {@link #isNotLost}, so that it also matches a run record whose times are missing or have a
	 * wrong type: no comparison with a time matches such a value.
	 */
	static Criteria isLost(Instant now) {
		return new Criteria().norOperator(isNotLost(now));
	}

	private static Criteria isAfter(Instant limit) {
		return new Criteria().orOperator(where(RunDocument.SIGN_OF_LIFE).gt(limit),
				where(RunDocument.SIGN_OF_LIFE).is(null).and(RunDocument.STARTED_AT).gt(limit));
	}

	private static Criteria isNotBefore(Instant limit) {
		return new Criteria().orOperator(where(RunDocument.SIGN_OF_LIFE).gte(limit),
				where(RunDocument.SIGN_OF_LIFE).is(null).and(RunDocument.STARTED_AT).gte(limit));
	}

}
