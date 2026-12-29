package io.opencelium.core.trigger.schedule;

import java.util.List;

sealed interface ListWriteResult {

	record Written() implements ListWriteResult {

	}

	record Invalid(List<FieldError> errors) implements ListWriteResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/// `keys` also has the schedules without access to their workflow, and it must not tell the 2 cases apart.
	record NotFound(List<String> keys) implements ListWriteResult {

		public NotFound {
			keys = List.copyOf(keys);
		}

	}

}
