package io.opencelium.common.transport;

/**
 * The limits of 1 run, in the units of the installation settings: the values that these settings had at the start of the
 * run.
 *
 * @param maxResponseSizeMb     the largest size of a body that a path reads, in MB
 * @param maxPathSeconds        the longest time of all path evaluations of 1 answer together, in seconds
 * @param maxPathMemoryMb       the most memory of all path evaluations of 1 answer or of 1 kept value together, in MB
 * @param maxExpressionMemoryMb the memory of all values that 1 calculation of an expression reads and makes, in MB
 * @param maxExpressionSeconds  the longest time of 1 calculation of an expression, in seconds
 * @param maxPages              the most pages of a list that 1 node reads in 1 execution
 * @param maxScriptSeconds      the longest time of 1 script without its waits, in seconds
 * @param maxScriptMemoryMb     the most memory of 1 script, in MB
 */
public record RunLimits(int maxResponseSizeMb, int maxPathSeconds, int maxPathMemoryMb, int maxExpressionMemoryMb,
		int maxExpressionSeconds, int maxPages, int maxScriptSeconds, int maxScriptMemoryMb) {

	/** The limits of a run that names no limit for its scripts: each script has 5 seconds and 128 MB. */
	public RunLimits(int maxResponseSizeMb, int maxPathSeconds, int maxPathMemoryMb, int maxExpressionMemoryMb,
			int maxExpressionSeconds, int maxPages) {
		this(maxResponseSizeMb, maxPathSeconds, maxPathMemoryMb, maxExpressionMemoryMb, maxExpressionSeconds, maxPages, 5,
				128);
	}

}
