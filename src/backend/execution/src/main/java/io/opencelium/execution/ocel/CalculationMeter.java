package io.opencelium.execution.ocel;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Applies the limits of a run to 1 calculation. The calculation tells it each value that it reads or makes, and each
 * step of its work. Above a limit, the meter ends the calculation with a {@link FailedCalculationException}.
 * <ul>
 * <li>The memory is the sum of the {@link MemoryEstimate} of each value and of the memory of each comparison with a
 * pattern, also when the calculation does not use it any more. The process can give the calculation less memory than the
 * limit of the run, and the error above it then names the process.</li>
 * <li>The time is the time of the work. The clock stops while the calculation waits for an answer of the run, and during
 * each pause. So the calculations of other runs, which work in the pauses, do not end this one.</li>
 * </ul>
 * Nothing stops a calculation from outside, and Java takes no processor away from its virtual thread. So the meter also
 * pauses the thread after each millisecond of work, and the threads of the other runs get the processor. A pause has 2
 * parts, because each part alone lets some threads wait until the end of the long calculations. With only a yield, other
 * threads do not get the processor of 1 long calculation. With only a park, a new thread does not start when there are
 * more long calculations than processors. An interrupt of the thread ends the calculation, because its node is cancelled.
 * <p>
 * An object is for 1 calculation on 1 thread. A calculation that starts again gets a new one.
 */
final class CalculationMeter {

	/**
	 * A look at the clock needs some nanoseconds, and almost all steps some microseconds or less, so the looks need almost
	 * no time, and there are 1 or more in a millisecond. Only 2 kinds of steps need more. One compares or copies a large
	 * text, a long field name, or the table of a large list or object. The memory limit is its bound, because it counts each
	 * character, element and field. The other compares 1 character with each part of a very large pattern. The limits of a
	 * pattern are its bound, and the looks are then some milliseconds apart.
	 */
	private static final int STEPS_BETWEEN_LOOKS = 100;

	private static final long NANOS_BETWEEN_PAUSES = Duration.ofMillis(1).toNanos();

	/** The shortest time for which a thread gives its processor away. */
	private static final long NANOS_OF_A_PARK = 1;

	private final LongSupplier nanoTime;

	private final long maxNanos;

	private final long maxBytes;

	/** {@code true} when {@link #maxBytes} comes from the process, because it has less memory than the limit of the run. */
	private final boolean processIsTheLimit;

	/** The start of the calculation. Each wait for an answer and each pause moves it, so the time after it has none. */
	private long startNanos;

	/** The time of the work at the last pause. */
	private long nanosAtLastPause;

	private long bytes;

	private int stepsToNextLook = STEPS_BETWEEN_LOOKS;

	/**
	 * The time of the calculation starts now.
	 *
	 * @param limits   the limits of the run
	 * @param maxBytes the memory that the calculation can use now, in bytes: the memory limit of the run or less
	 * @param nanoTime the clock, which gives nanoseconds as {@link System#nanoTime()} does
	 */
	CalculationMeter(CalculationLimits limits, long maxBytes, LongSupplier nanoTime) {
		this.nanoTime = nanoTime;
		this.maxNanos = limits.maxExpressionTime().toNanos();
		this.maxBytes = maxBytes;
		this.processIsTheLimit = maxBytes < limits.maxExpressionMemoryBytes();
		this.startNanos = nanoTime.getAsLong();
	}

	/** Gets an answer of the run. The time until the answer does not count. */
	<T> T withoutTime(Supplier<T> question) {
		long before = nanoTime.getAsLong();
		T answer = question.get();
		startNanos += nanoTime.getAsLong() - before;
		return answer;
	}

	/**
	 * Counts the memory of a value with all of its elements and fields. It stops at the first part above the limit. The
	 * method calls itself for each level, and the levels of a value of a run have a limit.
	 *
	 * @param value    the JSON value, as {@link ValueAnswer.Value} describes it
	 * @param position the start of the part of the expression with the value, for an error
	 */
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

	/**
	 * Counts memory that the calculation uses next.
	 *
	 * @param position the start of the part of the expression that uses it, for an error
	 */
	void addBytes(long nextBytes, int position) {
		bytes += nextBytes;
		if (isAboveMemory()) {
			throw processIsTheLimit ? FailedCalculationException.aboveMemoryOfTheProcess(position)
					: FailedCalculationException.aboveMemory(position);
		}
	}

	/** @return {@code true} when the calculation ended because it needs more memory than this meter permits */
	boolean isAboveMemory() {
		return bytes > maxBytes;
	}

	/**
	 * Counts 1 step of the work, for example 1 element of a list. Each loop over a value of the run calls it, because only
	 * these calls end the calculation at its time limit, let the other runs continue, and see an interrupt.
	 *
	 * @param position the start of the part of the expression that works, for an error
	 */
	void step(int position) {
		steps(1, position);
	}

	/**
	 * Counts the steps of a part of the work that nothing can interrupt, for example 1 step for each character of some
	 * thousand characters. There is 1 look at the clock or none, so the part must need less than a millisecond.
	 *
	 * @param position the start of the part of the expression that works, for an error
	 */
	void steps(int steps, int position) {
		stepsToNextLook -= steps;
		if (stepsToNextLook <= 0) {
			stepsToNextLook = STEPS_BETWEEN_LOOKS;
			look(position);
		}
	}

	/**
	 * Gives a text to a reader that has no steps itself, for example to a regular expression.
	 *
	 * @param position the start of the part of the expression that reads the text, for an error
	 * @return the same characters; the read of each one is 1 step
	 */
	CharSequence withSteps(String text, int position) {
		return new TextWithSteps(text, position, this);
	}

	/** @throws CancellationException when the thread is interrupted; it keeps its interrupt flag */
	void checkInterrupt() {
		if (Thread.currentThread().isInterrupted()) {
			throw stopped();
		}
	}

	/** @return the exception of a calculation whose node is cancelled */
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
			LockSupport.parkNanos(NANOS_OF_A_PARK);
			Thread.yield();
			startNanos = nanoTime.getAsLong() - nanos;
			nanosAtLastPause = nanos;
		}
	}

	/** The text form is the text, as each {@link CharSequence} gives it. */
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
