package io.opencelium.core.invoker.edit;

import java.util.List;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.shared.InvokerError;

/**
 * The text of a result shows no model and no check error: a log line can show it, and the model can hold a credential.
 */
sealed interface ChangeResult {

	record Changed(Invoker invoker, long revision) implements ChangeResult {

		@Override
		public String toString() {
			return "Changed[revision=" + revision + "]";
		}

	}

	record Refused(InvokerError error) implements ChangeResult {

	}

	record Denied(ResourceAccessDeniedException refusal) implements ChangeResult {

	}

	record Invalid(List<CheckError> errors) implements ChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

		@Override
		public String toString() {
			return "Invalid[errors=" + errors.size() + "]";
		}

	}

}
