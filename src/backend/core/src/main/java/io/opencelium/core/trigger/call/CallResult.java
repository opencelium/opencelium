package io.opencelium.core.trigger.call;

sealed interface CallResult {

	record Started(String run) implements CallResult {

	}

	/// For each reason of a refusal: the result must not show that the webhook exists.
	record NotFound() implements CallResult {

	}

	record BodyTooLarge() implements CallResult {

	}

	record Skipped() implements CallResult {

	}

	record QueueFull() implements CallResult {

	}

	/// The log has the line of this failure already.
	record Failed() implements CallResult {

	}

}
