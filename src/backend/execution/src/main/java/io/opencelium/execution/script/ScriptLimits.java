package io.opencelium.execution.script;

import java.time.Duration;

public record ScriptLimits(int maxScriptSeconds, int maxScriptMemoryMb) {

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	public Duration maxScriptTime() {
		return Duration.ofSeconds(maxScriptSeconds);
	}

	public long maxScriptMemoryBytes() {
		return maxScriptMemoryMb * BYTES_OF_1_MB;
	}

}
