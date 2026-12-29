package io.opencelium.core.invoker.store;

import java.util.List;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.shared.InvokerError;

/**
 * The text of a result shows no model and no check error: a log line can show it, and the model can hold a credential.
 */
sealed interface MakeResult {

	record Made(String key, Invoker invoker, long revision) implements MakeResult {

		@Override
		public String toString() {
			return "Made[key=" + key + ", revision=" + revision + "]";
		}

	}

	record Invalid(List<CheckError> errors) implements MakeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

		@Override
		public String toString() {
			return "Invalid[errors=" + errors.size() + "]";
		}

	}

	record Refused(InvokerError error) implements MakeResult {

	}

}
