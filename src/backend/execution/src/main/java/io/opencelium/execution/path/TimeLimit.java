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

	static TimeLimit none() {
		return NONE;
	}

	static TimeLimit until(long deadlineNanos) {
		return new TimeLimit(deadlineNanos, true, System::nanoTime);
	}

	/** A time limit that starts now. */
	static TimeLimit after(Duration time, LongSupplier nanoTime) {
		return new TimeLimit(nanoTime.getAsLong() + time.toNanos(), true, nanoTime);
	}

	/** @return {@code true} when the time has ended; compares by the difference, so that a wrap of the clock is safe */
	boolean hasEnded() {
		return limited && nanoTime.getAsLong() - deadlineNanos >= 0;
	}

	long remainingNanos() {
		return limited ? deadlineNanos - nanoTime.getAsLong() : Long.MAX_VALUE;
	}

}
