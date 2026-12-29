package io.opencelium.execution.ocel;

import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.function.LongSupplier;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.path.MemoryBudget.Portion;

final class CalculationSteps {

	/** Path evaluations can take a half of the heap and scripts an eighth, so this part cannot be much larger. */
	private static final int CALCULATIONS_DIVISOR = 4;

	private static final int SMALL_PARTS_DIVISOR = 8;

	/** Far more than processors, because a calculation keeps its part while the run looks for an answer. */
	private static final int MIN_SMALL_PARTS = 64;

	/** A larger heap gives more parts and not larger ones, because it is for many runs at the same time. */
	private static final long SMALL_PART_OF_A_LARGE_HEAP = 1024L * 1024;

	private static final long WITHOUT_TIME_LIMIT = Long.MAX_VALUE;

	private final LongSupplier nanoTime;

	private final Semaphore smallParts;

	private final long smallPart;

	private final long largeMemory;

	/** Apart from the small parts, so that a small calculation never waits for a large one. */
	private final MemoryBudget memoryOfTheSecondStep;

	CalculationSteps(LongSupplier nanoTime, long maxHeapBytes) {
		this.nanoTime = nanoTime;
		long memory = maxHeapBytes / CALCULATIONS_DIVISOR;
		long smallMemory = memory / SMALL_PARTS_DIVISOR;
		int parts = Math.clamp(smallMemory / SMALL_PART_OF_A_LARGE_HEAP, MIN_SMALL_PARTS, Integer.MAX_VALUE);
		// Fair, so that no calculation waits for ever.
		this.smallParts = new Semaphore(parts, true);
		// 256 kB for a heap of 512 MB: sufficient for 1 text of 100,000 characters.
		this.smallPart = smallMemory / parts;
		this.largeMemory = memory - smallMemory;
		this.memoryOfTheSecondStep = new MemoryBudget(largeMemory);
	}

	<T> CalculationResult<T> resultOf(CalculationLimits limits, Function<CalculationMeter, Calculated<T>> calculation) {
		long largePart = Math.min(limits.maxExpressionMemoryBytes(), largeMemory);
		try {
			Optional<CalculationResult<T>> result = resultInSmallPart(limits, largePart, calculation);
			// The small part is free again here: 2 calculations that keep their memory and wait for more could wait for
			// each other for ever. The second start is safe, because a calculation changes no data and the run gives
			// the same answers again.
			return result.isPresent() ? result.get() : resultInLargePart(limits, largePart, calculation);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw CalculationMeter.stopped();
		}
	}

	private <T> Optional<CalculationResult<T>> resultInSmallPart(CalculationLimits limits, long largePart,
			Function<CalculationMeter, Calculated<T>> calculation) throws InterruptedException {
		smallParts.acquire();
		try {
			// Only after the wait, because the time of a wait does not count.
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
		// A small calculation ends before its first look at the interrupt, and a cancelled node must get no result.
		meter.checkInterrupt();
		return result;
	}

}
