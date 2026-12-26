package io.opencelium.execution.script.quickjs;

/**
 * What the caller of a sandbox gets at the end of its wait.
 *
 * @param <T> the type of the result of the sandbox
 */
sealed interface WorkResult<T> {

	/** The sandbox ended in its time limit. */
	record Done<T>(T value) implements WorkResult<T> {

	}

	/** The time limit of the sandbox ended first. */
	record AboveTime<T>() implements WorkResult<T> {

	}

	/** No memory or no thread was free in the time that the caller could wait, so the sandbox did not start. */
	record NotStarted<T>() implements WorkResult<T> {

	}

}
