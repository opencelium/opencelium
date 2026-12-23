package io.opencelium.execution.path;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * The end of the time that the evaluation of the error conditions of 1 response has, or no end. The class does not
 * change, so the caller of an evaluation and the thread that does it can both read it.
 */
final class TimeLimit {

	private static final TimeLimit NONE = new TimeLimit(0, false);

	private final long deadlineNanos;

	private final boolean limited;

	private TimeLimit(long deadlineNanos, boolean limited) {
		this.deadlineNanos = deadlineNanos;
		this.limited = limited;
	}

	/** @return the time limit without an end */
	static TimeLimit none() {
		return NONE;
	}

	/** @param deadlineNanos the end of the time as a value of {@link System#nanoTime()} */
	static TimeLimit until(long deadlineNanos) {
		return new TimeLimit(deadlineNanos, true);
	}

	/**
	 * A time limit that starts now.
	 *
	 * @param time     the time to the end
	 * @param nanoTime the clock of the time limit, which gives nanoseconds as {@link System#nanoTime()} does
	 */
	static TimeLimit after(Duration time, LongSupplier nanoTime) {
		throw new UnsupportedOperationException();
	}

	/** @return {@code true} when the time has ended; compares by the difference, so that a wrap of the clock is safe */
	boolean hasEnded() {
		return limited && System.nanoTime() - deadlineNanos >= 0;
	}

	/** @return the nanoseconds to the end; 0 or less when the time has ended; only for a time limit with an end */
	long remainingNanos() {
		return deadlineNanos - System.nanoTime();
	}

}
