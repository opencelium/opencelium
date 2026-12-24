package io.opencelium.execution.path;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * The end of the time that the evaluations of 1 response have, or no end. The time of a request operation, for example
 * the error conditions of a response, ends at a deadline that the caller gives. The class does not change, so the caller
 * and the thread of the evaluation can both read that end. The time of the evaluations of a run starts when their thread
 * starts, so only that thread reads it.
 */
final class TimeLimit {

	private static final TimeLimit NONE = new TimeLimit(0, false, System::nanoTime);

	private final long deadlineNanos;

	private final boolean limited;

	private final LongSupplier nanoTime;

	private TimeLimit(long deadlineNanos, boolean limited, LongSupplier nanoTime) {
		this.deadlineNanos = deadlineNanos;
		this.limited = limited;
		this.nanoTime = nanoTime;
	}

	/** @return the time limit without an end */
	static TimeLimit none() {
		return NONE;
	}

	/** @param deadlineNanos the end of the time as a value of {@link System#nanoTime()} */
	static TimeLimit until(long deadlineNanos) {
		return new TimeLimit(deadlineNanos, true, System::nanoTime);
	}

	/**
	 * A time limit that starts now.
	 *
	 * @param time     the time to the end
	 * @param nanoTime the clock of the time limit, which gives nanoseconds as {@link System#nanoTime()} does
	 */
	static TimeLimit after(Duration time, LongSupplier nanoTime) {
		return new TimeLimit(nanoTime.getAsLong() + time.toNanos(), true, nanoTime);
	}

	/** @return {@code true} when the time has ended; compares by the difference, so that a wrap of the clock is safe */
	boolean hasEnded() {
		return limited && nanoTime.getAsLong() - deadlineNanos >= 0;
	}

	/**
	 * @return the nanoseconds to the end; 0 or less when the time has ended; {@link Long#MAX_VALUE} for the time limit
	 *         without an end
	 */
	long remainingNanos() {
		return limited ? deadlineNanos - nanoTime.getAsLong() : Long.MAX_VALUE;
	}

}
