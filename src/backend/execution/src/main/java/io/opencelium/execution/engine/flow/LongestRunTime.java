package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

import io.opencelium.common.transport.ReportedError;

/**
 * The longest run time of 1 run. The time starts with this object, so the engine makes it at the start of the flow: the wait
 * of the run before its flow does not count.
 * <p>
 * Nothing wakes a thread at the end of the time. The object compares the clock only when a thread asks, which is sufficient,
 * because the end of the time interrupts no open request.
 */
public final class LongestRunTime {

	private final InstantSource clock;

	private final Instant start;

	private final Duration longest;

	/** Made at the start of the time, because the JVM can have no memory for it at the end. */
	private final ReportedError error;

	/** Nothing takes the end of the time back, so a clock that somebody sets back does not start the run again. */
	private volatile boolean over;

	/**
	 * @param clock   gives the start of the flow, which is the current time of the clock, and each later time
	 * @param longest the longest run time, which the message of the error names
	 */
	public LongestRunTime(InstantSource clock, Duration longest) {
		this.clock = clock;
		this.start = clock.instant();
		this.longest = longest;
		this.error = new ReportedError(null, null, "run-too-long", null,
				"The run did not end in its longest run time of " + longest.toSeconds() + " seconds, so OpenCelium stopped it."
						+ " The field maxDurationSeconds of the workflow and the setting runs.max-duration-hours limit this"
						+ " time.");
	}

	/**
	 * Compares the longest run time with the clock. Each thread can call it at each time. It waits for no lock, and it throws
	 * nothing when the JVM has no memory.
	 *
	 * @return {@code true} from the first call at the end of the time or later
	 */
	boolean isOver() {
		// Only a change to true, because another thread can see the end after this one read an earlier time.
		if (!over && isOverNow()) {
			over = true;
		}
		return over;
	}

	/** Compares the elapsed time and not the time of the end, because a very long run time has no such time. */
	private boolean isOverNow() {
		try {
			return Duration.between(start, clock.instant()).compareTo(longest) >= 0;
		}
		catch (OutOfMemoryError noMemory) {
			// The run can need its stop sign for exactly this fault. The next call compares the time again.
			return false;
		}
	}

	/** @return the error of a run that this time stopped */
	ReportedError error() {
		return error;
	}

}
