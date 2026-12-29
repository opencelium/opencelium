package io.opencelium.execution.ocel;

import java.time.Duration;

public record CalculationLimits(int maxExpressionMemoryMb, int maxExpressionSeconds) {

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	long maxExpressionMemoryBytes() {
		return maxExpressionMemoryMb * BYTES_OF_1_MB;
	}

	Duration maxExpressionTime() {
		return Duration.ofSeconds(maxExpressionSeconds);
	}

}
