package io.opencelium.execution.script;

import java.time.Duration;

/**
 * The limits of a run for 1 script, in the units of the installation settings. A run keeps the limits that it got at its
 * start. The settings give the defaults and the valid values, and this type has no copy of them. 1 MB is 1,048,576 bytes.
 */
public record ScriptLimits(int maxScriptSeconds, int maxScriptMemoryMb) {

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	public Duration maxScriptTime() {
		return Duration.ofSeconds(maxScriptSeconds);
	}

	public long maxScriptMemoryBytes() {
		return maxScriptMemoryMb * BYTES_OF_1_MB;
	}

}
