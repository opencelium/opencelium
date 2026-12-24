package io.opencelium.execution.authentication;

import io.opencelium.execution.request.RequestOutcome;

/** What the build and the send of 1 request of an invoker gave. */
sealed interface Attempt {

	/**
	 * The request went out.
	 *
	 * @param outcome    what the request client gave back
	 * @param durationMs the time of the send in milliseconds; {@code null} when no full response came
	 */
	record Made(RequestOutcome outcome, Long durationMs) implements Attempt {

	}

	/** The request did not go out, for this reason. */
	record Refused(Refusal reason) implements Attempt {

	}

}
