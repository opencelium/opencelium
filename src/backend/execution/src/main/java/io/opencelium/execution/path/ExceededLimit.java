package io.opencelium.execution.path;

/** The limit that the evaluation of a path went above. */
public enum ExceededLimit {

	/**
	 * The size of a body with a JSON media type, or of a JSON value that a path reads as such a body,
	 * {@link PathLimits#maxResponseSizeMb()}. No path reads another body.
	 */
	RESPONSE_SIZE,

	/**
	 * The levels of the body that the path reads: 1,000, a fixed value. The outer object or array is the first level. A
	 * value that a run keeps as a JSON text can have 1,100 levels, for the lists around the values of a body.
	 */
	LEVELS,

	/**
	 * The digits of a number in the body that the path reads: 1,000, a fixed value. It is for each number of the body,
	 * also when the path names another value.
	 */
	DIGITS,

	/**
	 * The time of the parse of the body, of the walk of the path and of the JSON text of a kept value together,
	 * {@link PathLimits#maxPathSeconds()}.
	 */
	TIME,

	/**
	 * The memory of the parse of the body, of the walk of the path and of the JSON text of a kept value together,
	 * {@link PathLimits#maxPathMemoryMb()}, or the memory that the application has for 1 evaluation when that is less. An
	 * evaluation whose memory nothing can measure is above this limit too.
	 */
	MEMORY,

	/**
	 * A value that a filter of the path compares, with fixed limits: a number, also at the start of a text, has 100
	 * digits or less. A text in a compared list has 10,000 characters or less when it starts with <code>[</code> or
	 * <code>{</code>, and 500 or less when it starts with {@code $} or {@code @}. Each list whose elements the filter
	 * compares has 10,000 elements or less. With {@code contains}, each compared text has 1,000,000 characters or less,
	 * and 10,000 or less when the right side is a path.
	 */
	COMPARISON

}
