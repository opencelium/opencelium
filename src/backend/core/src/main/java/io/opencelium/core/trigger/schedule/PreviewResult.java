package io.opencelium.core.trigger.schedule;

import java.time.Instant;
import java.util.List;

import io.opencelium.core.trigger.shared.FieldError;

sealed interface PreviewResult {

	record Previewed(String timeZone, List<Instant> nextTimes) implements PreviewResult {

		public Previewed {
			nextTimes = List.copyOf(nextTimes);
		}

	}

	record Invalid(List<FieldError> errors) implements PreviewResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/// Also for no access: the result must not show that the workflow exists.
	record WorkflowNotFound() implements PreviewResult {

	}

}
