package io.opencelium.execution.script;

import java.time.Duration;

/**
 * The limits of a run for 1 script, in the units of the installation settings. A run keeps the limits that it got at its
 * start. The settings give the defaults and the valid values, and this type has no copy of them. 1 MB is 1,048,576 bytes.
 *
 * @param maxScriptSeconds  the longest time of 1 script, in seconds. The wait for a free thread or for memory does not
 *                          count.
 * @param maxScriptMemoryMb the most memory of 1 script, in MB. A process with less memory for all of its scripts gives 1
 *                          script only that memory.
 */
public record ScriptLimits(int maxScriptSeconds, int maxScriptMemoryMb) {

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	/** @return {@link #maxScriptSeconds} as a time */
	public Duration maxScriptTime() {
		return Duration.ofSeconds(maxScriptSeconds);
	}

	/** @return {@link #maxScriptMemoryMb} in bytes */
	public long maxScriptMemoryBytes() {
		return maxScriptMemoryMb * BYTES_OF_1_MB;
	}

}
