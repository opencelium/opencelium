package io.opencelium.core.invoker.edit;

import java.util.List;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.shared.InvokerError;

/**
 * The result of a change of an invoker: the full invoker, 1 operation, or some parts. The text of a result shows no
 * model and no error, because a log line can show it and the model holds each value of the body, which can be a
 * credential.
 */
sealed interface ChangeResult {

	/** Core kept the change. */
	record Changed(Invoker invoker, long revision) implements ChangeResult {

		@Override
		public String toString() {
			return "Changed[revision=" + revision + "]";
		}

	}

	/**
	 * Core kept nothing, because the request breaks a condition that has its own error response, for example an old
	 * revision number or a name in use.
	 */
	record Refused(InvokerError error) implements ChangeResult {

	}

	/**
	 * Core kept nothing, because the access level of the OpenCelium user on the invoker is below the access level that
	 * a change needs. The result holds the refusal of the access control, so that the endpoint gives it to the
	 * access-denied handler of the security chain and not to the handling of an unexpected error of the change.
	 */
	record Denied(ResourceAccessDeniedException refusal) implements ChangeResult {

	}

	/** Core kept nothing, because the JSON form breaks the check. */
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
