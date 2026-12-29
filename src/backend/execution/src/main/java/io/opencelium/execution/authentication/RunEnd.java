package io.opencelium.execution.authentication;

/**
 * {@code afterAnotherOne} is {@code true} when the run sent another request before, which can have an effect in the
 * external system.
 */
public sealed interface RunEnd<R> {

	record Last<R>(R result, boolean afterAnotherOne) implements RunEnd<R> {

	}

	record FailedStep<R>(SentRequest step) implements RunEnd<R> {

	}

	/** {@code stepId} is {@code null} for the last request. */
	record Refused<R>(String stepId, Refusal reason, boolean afterAnotherOne) implements RunEnd<R> {

	}

	record Stopped<R>() implements RunEnd<R> {

	}

}
