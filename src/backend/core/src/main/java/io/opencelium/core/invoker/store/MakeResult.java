package io.opencelium.core.invoker.store;

import java.util.List;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.shared.InvokerError;

/**
 * The result of the make of a new invoker from its JSON form. Each result tells what the make did, so that the endpoint
 * gives each of them its own response. The text of a result shows no model and no error, because a log line can show
 * it and the model holds each value of the body, which can be a credential.
 */
sealed interface MakeResult {

	/** Core kept the new invoker. */
	record Made(String key, Invoker invoker, long revision) implements MakeResult {

		@Override
		public String toString() {
			return "Made[key=" + key + ", revision=" + revision + "]";
		}

	}

	/** Core kept nothing, because the JSON form breaks the check. */
	record Invalid(List<CheckError> errors) implements MakeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

		@Override
		public String toString() {
			return "Invalid[errors=" + errors.size() + "]";
		}

	}

	/**
	 * Core kept nothing, because the request breaks a condition that has its own error response: a body above the size
	 * limit, a body that is no JSON object, or an invoker name that another invoker of the owner has.
	 */
	record Refused(InvokerError error) implements MakeResult {

	}

}
