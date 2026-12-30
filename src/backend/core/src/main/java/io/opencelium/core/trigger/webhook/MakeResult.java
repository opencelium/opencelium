package io.opencelium.core.trigger.webhook;

import java.util.List;

import io.opencelium.core.trigger.shared.FieldError;

sealed interface MakeResult {

	record Made(WebhookView webhook, AccessKey accessKey) implements MakeResult {

	}

	record Invalid(List<FieldError> errors) implements MakeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/// Also for no access: the result must not show that the workflow exists.
	record WorkflowNotFound() implements MakeResult {

	}

}
