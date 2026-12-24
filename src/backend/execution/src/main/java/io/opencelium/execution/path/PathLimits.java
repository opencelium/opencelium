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
 *                          the body counts, and the wait for a free thread or for memory does not. An answer with a value
 *                          for each round of a LOOP is 1 answer.
 * @param maxPathMemoryMb   the most memory that the evaluations of 1 answer or of 1 kept value can allocate, in MB. The
 *                          parse of the body, the walk of the path and each JSON text count together, and so do all
 *                          texts of an answer with a value for each round of a LOOP. The parse of a kept body also counts
 *                          when an evaluation before this one did it. A limit above the memory that the application has for
 *                          1 evaluation is no error: the evaluation then has that memory.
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
