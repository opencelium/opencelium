package io.opencelium.execution.path;

public enum ExceededLimit {

	RESPONSE_SIZE,

	LEVELS,

	DIGITS,

	TIME,

	/** Also when the application has less memory than the limit of the run, or the JVM cannot measure the memory. */
	MEMORY,

	COMPARISON

}
