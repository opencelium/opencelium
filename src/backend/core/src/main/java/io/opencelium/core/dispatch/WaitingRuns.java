package io.opencelium.core.dispatch;

import java.time.Clock;
import java.time.Instant;

import org.springframework.stereotype.Component;

/**
 * Counts the bytes of the job messages of all waiting runs that this process gave to its engine, so that many starts do
 * not use all memory of core. The count is only in memory, so it starts at 0 after a restart of core.
 */
@Component
final class WaitingRuns {

	private final Clock clock;

	WaitingRuns(Clock clock) {
		this.clock = clock;
	}

	/**
	 * Counts the job message of a run that will wait for its start, when the limit has space for it. A run whose latest
	 * start time is there does not wait any more, so its job message does not count.
	 *
	 * @param run         the run ID
	 * @param bytes       the size of the job message, as the transport gets it
	 * @param startBefore the latest start time of the run
	 * @param maxBytes    the most bytes of the job messages of all waiting runs together, also with this one
	 * @return {@code true} when the job message counts now; {@code false} when all job messages together would be above
	 *         the limit, and nothing changed
	 */
	boolean add(String run, long bytes, Instant startBefore, long maxBytes) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Gives back the space of a run that does not wait any more. Nothing changes for a run that does not count, or not any
	 * more.
	 *
	 * @param run the run ID
	 */
	void remove(String run) {
		throw new UnsupportedOperationException();
	}

}
