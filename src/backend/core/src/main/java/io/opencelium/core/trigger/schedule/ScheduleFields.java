package io.opencelium.core.trigger.schedule;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldRules;

/// `workflow`, `name` and `cron` are null when `errors` names them.
record ScheduleFields(@Nullable String workflow, @Nullable String name, @Nullable String cron, boolean enabled,
		List<FieldError> errors) {

	static final String CRON = "cron";

	private static final Set<String> FIELDS = Set.of(FieldRules.WORKFLOW, FieldRules.NAME, CRON, FieldRules.ENABLED);

	ScheduleFields {
		errors = List.copyOf(errors);
	}

	static ScheduleFields examine(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		String workflow = FieldRules.text(FieldRules.WORKFLOW, body, errors);
		String name = FieldRules.name(body, errors);
		String cron = FieldRules.text(CRON, body, errors);
		boolean enabled = FieldRules.enabled(body, errors);
		FieldRules.refuseOthers(FIELDS, body, errors);
		return new ScheduleFields(workflow, name, cron, enabled, errors);
	}

}
