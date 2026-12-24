package io.opencelium.execution.path;

import java.time.Duration;

/**
 * The limits of a run for the evaluation of a path, in the units of the installation settings. A run keeps the limits
 * that it got at its start. The settings give the defaults and the valid values, and this type has no copy of them.
 * 1 MB is 1,048,576 bytes.
 *
 * @param maxResponseSizeMb the largest body with a JSON media type that a path reads, in MB of its text in UTF-8. A body
 *                          with another media type has no limit of its size, because no path reads it: it is a text.
 *                          The JSON text of such a body that a run keeps has the 2 other limits. A JSON value that is
 *                          no response, for example the body of a request, has this limit for its compact JSON text,
 *                          and a text of {@link EvaluationThreads#valueInText} has it for the text itself.
 * @param maxPathSeconds    the longest time of the evaluations of 1 answer or of 1 kept value, in seconds. The parse of
 *                          the body counts, and the wait for a free thread does not. An answer with a value for each
 *                          round of a LOOP is 1 answer.
 * @param maxPathMemoryMb   the most memory that the evaluation of 1 path can allocate, in MB. The parse of the body and
 *                          the JSON text of a kept value each have their own measure with the same limit, so the walk of
 *                          the path always has the full limit.
 */
public record PathLimits(int maxResponseSizeMb, int maxPathSeconds, int maxPathMemoryMb) {

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	/** @return {@link #maxResponseSizeMb} in bytes */
	public long maxResponseBytes() {
		return maxResponseSizeMb * BYTES_OF_1_MB;
	}

	/** @return {@link #maxPathSeconds} as a time */
	Duration maxPathTime() {
		return Duration.ofSeconds(maxPathSeconds);
	}

	/** @return {@link #maxPathMemoryMb} in bytes */
	long maxPathMemoryBytes() {
		return maxPathMemoryMb * BYTES_OF_1_MB;
	}

}
