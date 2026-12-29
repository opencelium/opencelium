package io.opencelium.execution.path;

import java.time.Duration;

public record PathLimits(int maxResponseSizeMb, int maxPathSeconds, int maxPathMemoryMb) {

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	public long maxResponseBytes() {
		return maxResponseSizeMb * BYTES_OF_1_MB;
	}

	Duration maxPathTime() {
		return Duration.ofSeconds(maxPathSeconds);
	}

	long maxPathMemoryBytes() {
		return maxPathMemoryMb * BYTES_OF_1_MB;
	}

}
