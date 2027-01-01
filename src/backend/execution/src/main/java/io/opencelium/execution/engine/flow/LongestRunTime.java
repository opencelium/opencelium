package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

import io.opencelium.common.transport.ReportedError;

/**
 * Nothing wakes a thread at the end of the time: the object compares the clock only when a thread asks. This is
 * sufficient for an open request, because nothing interrupts it. A wait must end itself after {@link #left}.
 */
public final class LongestRunTime {

	private final InstantSource clock;

	private final Instant start;

	private final Duration longest;

	/** Made at the start of the time, because the JVM can have no memory for it at the end. */
	private final ReportedError error;

	/**
	 * Never false again: a clock that somebody sets back must not start the run again, and a thread that read an
	 * earlier time must not take the end back.
	 */
	private volatile boolean over;

	public LongestRunTime(InstantSource clock, Duration longest) {
		this.clock = clock;
		this.start = clock.instant();
		this.longest = longest;
		this.error = new ReportedError(null, null, "run-too-long", null,
				"The run did not end in its longest run time of " + longest.toSeconds() + " seconds, so OpenCelium stopped it."
						+ " The field maxDurationSeconds of the workflow and the setting runs.max-duration-hours limit this"
						+ " time.");
	}

	public LongestRunTime(InstantSource clock, Duration longest, Duration usedBefore) {
		throw new UnsupportedOperationException();
	}

	public Duration used() {
		throw new UnsupportedOperationException();
	}

	boolean isOver() {
		if (!over && isOverNow()) {
			over = true;
		}
		return over;
	}

	private boolean isOverNow() {
		try {
			return Duration.between(start, clock.instant()).compareTo(longest) >= 0;
		}
		catch (OutOfMemoryError noMemory) {
			// The run can need its stop sign for exactly this fault. The next call compares the time again.
			return false;
		}
	}

	Duration left() {
		return longest.minus(Duration.between(start, clock.instant()));
	}

	ReportedError error() {
		return error;
	}

}
