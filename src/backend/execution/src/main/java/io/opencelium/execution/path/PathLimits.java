package io.opencelium.execution.path;

import java.time.Duration;

/**
 * The limits of a run for the evaluation of a path, in the units of the installation settings. A run keeps the limits
 * that it got at its start. The settings give the defaults and the valid values, and this type has no copy of them.
 * 1 MB is 1,048,576 bytes.
 */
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
