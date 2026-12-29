package io.opencelium.core.trigger.schedule;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/// `keys` is empty when `errors` names it. `enabled` is null for a delete, and when `errors` names it.
record ScheduleKeys(List<String> keys, @Nullable Boolean enabled, List<FieldError> errors) {

	static ScheduleKeys examineSwitch(Map<String, @Nullable Object> body) {
		throw new UnsupportedOperationException();
	}

	static ScheduleKeys examineDelete(Map<String, @Nullable Object> body) {
		throw new UnsupportedOperationException();
	}

}
