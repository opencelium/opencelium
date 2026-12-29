package io.opencelium.execution.authentication;

/** The end of a run of the authentication steps with a last request of its caller. */
public sealed interface RunEnd<R> {

	/** Each needed step succeeded, and the last request ended the run. */
	record Last<R>(R result, boolean afterAnotherOne) implements RunEnd<R> {

	}

	/** An authentication step went out and failed. The run sent no request after it. */
	record FailedStep<R>(SentRequest step) implements RunEnd<R> {

	}

	/**
	 * A request cannot go out. The run sent no request after the ones before it.
	 *
	 * @param stepId          the ID of the authentication step; {@code null} for the last request, whose address the run
	 *                        examines before the first request
	 */
	record Refused<R>(String stepId, Refusal reason, boolean afterAnotherOne) implements RunEnd<R> {

	}

	/** The next request did not go out because of the {@link RunStop}. The requests before it can have an effect. */
	record Stopped<R>() implements RunEnd<R> {

	}

}
