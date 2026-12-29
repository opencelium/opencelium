package io.opencelium.execution.ocel;

import java.time.Duration;

/**
 * The limits of a run for 1 calculation of an expression, in the units of the installation settings. A run keeps the
 * limits that it got at its start. The settings give the defaults and the valid values, and this type has no copy of
 * them. 1 MB is 1,048,576 bytes.
 */
public record CalculationLimits(int maxExpressionMemoryMb, int maxExpressionSeconds) {

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	long maxExpressionMemoryBytes() {
		return maxExpressionMemoryMb * BYTES_OF_1_MB;
	}

	Duration maxExpressionTime() {
		return Duration.ofSeconds(maxExpressionSeconds);
	}

}
