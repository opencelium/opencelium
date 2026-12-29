package io.opencelium.core.trigger.schedule;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/// `workflow`, `name` and `cron` are null when `errors` names them.
record ScheduleFields(@Nullable String workflow, @Nullable String name, @Nullable String cron, boolean enabled,
		List<FieldError> errors) {

	static ScheduleFields examine(Map<String, @Nullable Object> body) {
		throw new UnsupportedOperationException("not implemented");
	}

}
