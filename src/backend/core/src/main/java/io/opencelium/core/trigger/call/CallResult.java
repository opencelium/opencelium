package io.opencelium.core.trigger.call;

import java.util.List;

import io.opencelium.core.trigger.shared.FieldError;

sealed interface CallResult {

	record Started(String run) implements CallResult {

	}

	/// For each reason of a refusal: the result must not show that the webhook exists.
	record NotFound() implements CallResult {

	}

	record BodyTooLarge() implements CallResult {

	}

	record ParametersIncorrect(List<FieldError> errors) implements CallResult {

		public ParametersIncorrect {
			errors = List.copyOf(errors);
		}

	}

	record Skipped() implements CallResult {

	}

	record QueueFull() implements CallResult {

	}

	/// The log has the line of this failure already.
	record Failed() implements CallResult {

	}

}
