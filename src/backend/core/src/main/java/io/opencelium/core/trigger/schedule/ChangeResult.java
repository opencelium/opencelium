package io.opencelium.core.trigger.schedule;

import java.util.List;

import io.opencelium.core.trigger.shared.FieldError;

sealed interface ChangeResult {

	record Changed(ScheduleWithRuns schedule) implements ChangeResult {

	}

	record Invalid(List<FieldError> errors) implements ChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/// Also for no access to the workflow: the result must not show that the schedule exists.
	record NotFound() implements ChangeResult {

	}

}
