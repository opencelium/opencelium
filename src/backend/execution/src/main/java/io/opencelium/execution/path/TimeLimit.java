package io.opencelium.execution.path;

import java.time.Duration;
import java.util.function.LongSupplier;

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

	static TimeLimit after(Duration time, LongSupplier nanoTime) {
		return new TimeLimit(nanoTime.getAsLong() + time.toNanos(), true, nanoTime);
	}

	boolean hasEnded() {
		// By the difference, so that a wrap of the clock is safe.
		return limited && nanoTime.getAsLong() - deadlineNanos >= 0;
	}

	long remainingNanos() {
		return limited ? deadlineNanos - nanoTime.getAsLong() : Long.MAX_VALUE;
	}

}
