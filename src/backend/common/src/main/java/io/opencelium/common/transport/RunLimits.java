package io.opencelium.common.transport;

/**
 * The limits of 1 run, in the units of the installation settings: the values that these settings had at the start of the
 * run.
 */
public record RunLimits(int maxResponseSizeMb, int maxPathSeconds, int maxPathMemoryMb, int maxExpressionMemoryMb,
		int maxExpressionSeconds, int maxPages, int maxScriptSeconds, int maxScriptMemoryMb) {

}
