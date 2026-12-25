package io.opencelium.execution.ocel;

import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.function.LongSupplier;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.path.MemoryBudget.Portion;

/**
 * Runs each calculation in 1 or 2 steps, so that all calculations at the same time stay in a quarter of the memory of the
 * process:
 * <ol>
 * <li>A calculation starts with a small part of the memory. Almost all calculations end here.</li>
 * <li>A calculation that needs more stops. It loses its values, and it gives its small part back. It starts again when the
 * memory of its full limit is free. This is safe, because a calculation changes no data, and because the run gives the
 * same answers again. The calculations get this memory in the order of their calls.</li>
 * </ol>
 * The small parts are never memory of the second step, and that memory is never a small part. So a calculation that needs
 * little memory waits only when each small part is in use, and never for the memory of a calculation that needs much. No
 * calculation has a part of this memory while it waits for more, so 2 calculations never wait for each other.
 * <p>
 * The memory limit of a run can be more than the second step has for all calculations. A calculation then gets all of this
 * memory, and its error names the process when it needs more.
 * <p>
 * A wait has no time limit, and its time does not count: each step has a {@link CalculationMeter} of its own, which starts
 * after the wait. Only an interrupt of the thread ends a wait.
 */
final class CalculationSteps {

	/** The calculations have the heap divided by this number. The other work of the process needs the rest. */
	private static final int CALCULATIONS_DIVISOR = 4;

	/** The small parts together have the memory of the calculations divided by this number. */
	private static final int SMALL_PARTS_DIVISOR = 8;

	/**
	 * A calculation keeps its small part while the run looks for an answer, so there are many more parts than processors.
	 * This number is the same for each small heap, and the size of a part follows from it. With a heap of 512 MB, a part has
	 * 256 kB, which is sufficient for 1 text of 100,000 characters or for 1,000 texts of 100 characters.
	 */
	private static final int MIN_SMALL_PARTS = 64;

	/**
	 * From a heap of 2 GB, a part has this size or some kB more, and a larger heap gives more parts. Such a heap is for many
	 * runs at the same time, and they need many parts more than they need large ones.
	 */
	private static final long SMALL_PART_OF_A_LARGE_HEAP = 1024L * 1024;

	private static final long WITHOUT_TIME_LIMIT = Long.MAX_VALUE;

	private final LongSupplier nanoTime;

	/** 1 permit for each small part. The permits go to the calculations in their order, so none of them waits for ever. */
	private final Semaphore smallParts;

	private final long smallPart;

	/** The most memory that all calculations in the second step have together, so also the most that 1 of them can get. */
	private final long largeMemory;

	private final MemoryBudget memoryOfTheSecondStep;

	/**
	 * @param nanoTime     the clock of the time limit, which gives nanoseconds as {@link System#nanoTime()} does
	 * @param maxHeapBytes the largest size of the heap of the JVM, in bytes
	 */
	CalculationSteps(LongSupplier nanoTime, long maxHeapBytes) {
		this.nanoTime = nanoTime;
		long memory = maxHeapBytes / CALCULATIONS_DIVISOR;
		long smallMemory = memory / SMALL_PARTS_DIVISOR;
		int parts = Math.clamp(smallMemory / SMALL_PART_OF_A_LARGE_HEAP, MIN_SMALL_PARTS, Integer.MAX_VALUE);
		this.smallParts = new Semaphore(parts, true);
		this.smallPart = smallMemory / parts;
		this.largeMemory = memory - smallMemory;
		this.memoryOfTheSecondStep = new MemoryBudget(largeMemory);
	}

	/**
	 * Runs a calculation on the thread of the caller.
	 *
	 * @param limits      the limits of the run
	 * @param calculation the calculation, which tells the meter its memory and its steps. It can run 2 times, and it keeps
	 *                    nothing for the second time.
	 * @return the value, or the error that ended the calculation
	 * @throws CancellationException when the thread is interrupted, also during a wait; it keeps its interrupt flag
	 */
	<T> CalculationResult<T> resultOf(CalculationLimits limits, Function<CalculationMeter, Calculated<T>> calculation) {
		long largePart = Math.min(limits.maxExpressionMemoryBytes(), largeMemory);
		try {
			Optional<CalculationResult<T>> result = resultInSmallPart(limits, largePart, calculation);
			return result.isPresent() ? result.get() : resultInLargePart(limits, largePart, calculation);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw CalculationMeter.stopped();
		}
	}

	/** @return the result; empty when the calculation needs more than the small part and can have more */
	private <T> Optional<CalculationResult<T>> resultInSmallPart(CalculationLimits limits, long largePart,
			Function<CalculationMeter, Calculated<T>> calculation) throws InterruptedException {
		smallParts.acquire();
		try {
			CalculationMeter meter = new CalculationMeter(limits, Math.min(smallPart, largePart), nanoTime);
			CalculationResult<T> result = resultOf(meter, calculation);
			return meter.isAboveMemory() && smallPart < largePart ? Optional.empty() : Optional.of(result);
		}
		finally {
			smallParts.release();
		}
	}

	private <T> CalculationResult<T> resultInLargePart(CalculationLimits limits, long largePart,
			Function<CalculationMeter, Calculated<T>> calculation) throws InterruptedException {
		// The large part is never more than the budget, so the budget always gives it.
		try (Portion _ = memoryOfTheSecondStep.take(largePart, WITHOUT_TIME_LIMIT).orElseThrow()) {
			return resultOf(new CalculationMeter(limits, largePart, nanoTime), calculation);
		}
	}

	private static <T> CalculationResult<T> resultOf(CalculationMeter meter,
			Function<CalculationMeter, Calculated<T>> calculation) {
		CalculationResult<T> result;
		try {
			result = calculation.apply(meter);
		}
		catch (FailedCalculationException failed) {
			result = failed.result();
		}
		// A small calculation ends before its first look at the interrupt, and a cancelled node gets no result.
		meter.checkInterrupt();
		return result;
	}

}
