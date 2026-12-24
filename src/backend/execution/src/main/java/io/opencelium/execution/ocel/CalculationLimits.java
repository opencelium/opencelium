package io.opencelium.execution.ocel;

import java.time.Duration;

/**
 * The limits of a run for 1 calculation of an expression, in the units of the installation settings. A run keeps the
 * limits that it got at its start. The settings give the defaults and the valid values, and this type has no copy of
 * them. 1 MB is 1,048,576 bytes.
 *
 * @param maxExpressionMemoryMb the approximate memory of all values that 1 calculation reads and makes, and of its
 *                              comparisons with a pattern, in MB. It is an estimate from the form of a value and of a
 *                              pattern, so the same values always give the same result.
 * @param maxExpressionSeconds  the longest time of the work of 1 calculation, in seconds. The time of the answers of
 *                              {@link RunValues} and the time that the calculation gives to other runs do not count.
 */
public record CalculationLimits(int maxExpressionMemoryMb, int maxExpressionSeconds) {

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	/** @return {@link #maxExpressionMemoryMb} in bytes */
	long maxExpressionMemoryBytes() {
		return maxExpressionMemoryMb * BYTES_OF_1_MB;
	}

	/** @return {@link #maxExpressionSeconds} as a time */
	Duration maxExpressionTime() {
		return Duration.ofSeconds(maxExpressionSeconds);
	}

}
