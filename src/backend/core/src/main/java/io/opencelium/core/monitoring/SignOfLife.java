package io.opencelium.core.monitoring;

import java.time.Duration;
import java.time.Instant;

import org.springframework.data.mongodb.core.query.Criteria;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The rule of a run whose process is lost. The turn of a run is its first sign of life. From then on, the process of the
 * run writes a sign of life into the run record again and again, also while the run waits for the engine. A run with an old
 * sign is failed, and it stays failed. This class is the only place with the rule: a read calculates the state with it, and
 * each change of a run record after the turn has it as a condition. So no change comes after an end that a read shows
 * already. Only the write of this end itself has the opposite condition.
 * <p>
 * The process of a started run also stops the run when its run record takes no write any more. This stop comes more than 1
 * minute before a read shows the run as failed, as the times of the worst case show, each one after the last sign of life:
 * <ul>
 * <li>Until 30 seconds, no write is due. So the run record is still up to date, although the next write fails.</li>
 * <li>The run can go on for 4 more minutes, and the watch looks at it each 500 milliseconds. So the engine stops it after 4
 * minutes and 31 seconds or earlier.</li>
 * <li>From 6 minutes on, a read shows the run as failed. The difference is large enough for a reading core instance whose
 * clock is some seconds ahead.</li>
 * </ul>
 */
final class SignOfLife {

	/** From this age of the last sign of life on, the run is failed. */
	private static final Duration LIMIT = Duration.ofMinutes(6);

	/** A run without another change gets a new sign of life when its last one has this age. */
	static final Duration INTERVAL = Duration.ofSeconds(30);

	/** The process stops a run whose run record was not up to date for this time. */
	static final Duration LONGEST_TIME_OUT_OF_DATE = Duration.ofMinutes(4);

	private SignOfLife() {
	}

	/**
	 * @param run a run record of a run that had its turn and did not end
	 * @return the time of the last sign of life; the start of the run for a started run without one
	 */
	static Instant lastOf(RunDocument run) {
		return run.signOfLife() == null ? run.startedAt() : run.signOfLife();
	}

	/**
	 * @param run a run record of a run that had its turn and did not end
	 * @return {@code true} when the process of the run is lost, so the run is failed since its last sign of life
	 */
	static boolean isLost(RunDocument run, Instant now) {
		return !lastOf(run).isAfter(now.minus(LIMIT));
	}

	/**
	 * Gives the opposite of {@link #isLost} as the condition of a change.
	 *
	 * @return the condition that the run record of a run that had its turn and did not end must match
	 */
	static Criteria isNotLost(Instant now) {
		Instant limit = now.minus(LIMIT);
		return new Criteria().orOperator(where(RunDocument.SIGN_OF_LIFE).gt(limit),
				where(RunDocument.SIGN_OF_LIFE).is(null).and(RunDocument.STARTED_AT).gt(limit));
	}

	/**
	 * Gives {@link #isLost(RunDocument, Instant)} as the condition of a search. It is the exact opposite of
	 * {@link #isNotLost}, so it also matches a run record whose times are missing or have a wrong type. No comparison with a
	 * time matches such a value.
	 *
	 * @return the condition that the run record of a run that had its turn and did not end must match
	 */
	static Criteria isLost(Instant now) {
		return new Criteria().norOperator(isNotLost(now));
	}

}
