package io.opencelium.execution.authentication;

/**
 * {@code afterAnotherOne} is {@code true} when the run sent another request before, which can have an effect in the
 * external system.
 */
public sealed interface RunEnd<R> {

	record Last<R>(R result, boolean afterAnotherOne) implements RunEnd<R> {

	}

	/** {@code refused}: the external system gets too many requests, so it refused the step. */
	record FailedStep<R>(SentRequest step, boolean refused) implements RunEnd<R> {

	}

	/** {@code stepId} is {@code null} for the last request. */
	record Refused<R>(String stepId, Refusal reason, boolean afterAnotherOne) implements RunEnd<R> {

	}

	record Stopped<R>() implements RunEnd<R> {

	}

}
