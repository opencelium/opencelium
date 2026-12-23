package io.opencelium.execution.path;

/** The limit that the evaluation of a path went above. */
public enum ExceededLimit {

	/** The size of a body with a JSON media type, {@link PathLimits#maxResponseSizeMb()}. No path reads another body. */
	RESPONSE_SIZE,

	/** The levels of the body that the path reads: 1,000, a fixed value. The outer object or array is the first level. */
	LEVELS,

	/** The time of the parse of the body and of the walk of the path together, {@link PathLimits#maxPathSeconds()}. */
	TIME,

	/**
	 * The memory of the parse of the body, or the memory of the walk of the path, {@link PathLimits#maxPathMemoryMb()}.
	 * Each of the 2 has its own measure. An evaluation whose memory nothing can measure is above this limit too.
	 */
	MEMORY

}
