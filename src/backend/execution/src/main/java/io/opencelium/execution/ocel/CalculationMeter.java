package io.opencelium.execution.ocel;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

final class CalculationMeter {

	/** Gives 1 look or more in a millisecond: almost each step needs some microseconds or less. */
	private static final int STEPS_BETWEEN_LOOKS = 100;

	private static final long NANOS_BETWEEN_PAUSES = Duration.ofMillis(1).toNanos();

	private static final long NANOS_OF_A_PARK = 1;

	private final LongSupplier nanoTime;

	private final long maxNanos;

	private final long maxBytes;

	private final boolean processIsTheLimit;

	/** Each wait for an answer and each pause moves it, so that the work of others does not end this calculation. */
	private long startNanos;

	private long nanosAtLastPause;

	private long bytes;

	private int stepsToNextLook = STEPS_BETWEEN_LOOKS;

	CalculationMeter(CalculationLimits limits, long maxBytes, LongSupplier nanoTime) {
		this.nanoTime = nanoTime;
		this.maxNanos = limits.maxExpressionTime().toNanos();
		this.maxBytes = maxBytes;
		this.processIsTheLimit = maxBytes < limits.maxExpressionMemoryBytes();
		this.startNanos = nanoTime.getAsLong();
	}

	<T> T withoutTime(Supplier<T> question) {
		long before = nanoTime.getAsLong();
		T answer = question.get();
		startNanos += nanoTime.getAsLong() - before;
		return answer;
	}

	/** The levels of a value of a run have a limit, so the recursion does not fill the stack of the thread. */
	void addValue(Object value, int position) {
		addBytes(MemoryEstimate.of(value), position);
		if (value instanceof List<?> list) {
			for (Object element : list) {
				step(position);
				addValue(element, position);
			}
		}
		else if (value instanceof Map<?, ?> object) {
			for (Map.Entry<?, ?> field : object.entrySet()) {
				step(position);
				addValue(field.getKey(), position);
				addValue(field.getValue(), position);
			}
		}
	}

	/** For a text or a list that can be large, the caller counts the memory before it makes the value. */
	void addBytes(long nextBytes, int position) {
		bytes += nextBytes;
		if (isAboveMemory()) {
			throw processIsTheLimit ? FailedCalculationException.aboveMemoryOfTheProcess(position)
					: FailedCalculationException.aboveMemory(position);
		}
	}

	boolean isAboveMemory() {
		return bytes > maxBytes;
	}

	/** Each loop over a value must call it, for the time limit, the pause for other runs and the interrupt. */
	void step(int position) {
		steps(1, position);
	}

	/** Gives 1 look at the clock or none, so the caller must need less than a millisecond for these steps. */
	void steps(int steps, int position) {
		stepsToNextLook -= steps;
		if (stepsToNextLook <= 0) {
			stepsToNextLook = STEPS_BETWEEN_LOOKS;
			look(position);
		}
	}

	CharSequence withSteps(String text, int position) {
		return new TextWithSteps(text, position, this);
	}

	void checkInterrupt() {
		if (Thread.currentThread().isInterrupted()) {
			throw stopped();
		}
	}

	static CancellationException stopped() {
		return new CancellationException("The calculation of an expression was stopped before its end.");
	}

	private void look(int position) {
		checkInterrupt();
		long nanos = nanoTime.getAsLong() - startNanos;
		if (nanos > maxNanos) {
			throw FailedCalculationException.aboveTime(position);
		}
		if (nanos - nanosAtLastPause >= NANOS_BETWEEN_PAUSES) {
			// Java takes no processor away from a virtual thread, and each of the 2 calls alone is not sufficient. With
			// only a yield, other threads do not get the processor of 1 long calculation. With only a park, a new
			// thread does not start when there are more long calculations than processors.
			LockSupport.parkNanos(NANOS_OF_A_PARK);
			Thread.yield();
			startNanos = nanoTime.getAsLong() - nanos;
			nanosAtLastPause = nanos;
		}
	}

	private record TextWithSteps(String text, int position, CalculationMeter meter) implements CharSequence {

		@Override
		public int length() {
			return text.length();
		}

		@Override
		public char charAt(int index) {
			meter.step(position);
			return text.charAt(index);
		}

		@Override
		public CharSequence subSequence(int start, int end) {
			return new TextWithSteps(text.substring(start, end), position, meter);
		}

		@Override
		public String toString() {
			return text;
		}

	}

}
