package io.opencelium.common.transport;

public record RunLimits(int maxResponseSizeMb, int maxPathSeconds, int maxPathMemoryMb, int maxExpressionMemoryMb,
		int maxExpressionSeconds, int maxPages, int maxScriptSeconds, int maxScriptMemoryMb, int maxDowntimeHours,
		int maxCrashes) {

	public RunLimits(int maxResponseSizeMb, int maxPathSeconds, int maxPathMemoryMb, int maxExpressionMemoryMb,
			int maxExpressionSeconds, int maxPages, int maxScriptSeconds, int maxScriptMemoryMb, int maxDowntimeHours) {
		this(maxResponseSizeMb, maxPathSeconds, maxPathMemoryMb, maxExpressionMemoryMb, maxExpressionSeconds, maxPages,
				maxScriptSeconds, maxScriptMemoryMb, maxDowntimeHours, 0);
	}

}
