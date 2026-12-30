package io.opencelium.core.trigger.schedule;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldRules;

/// `name`, `cron` and `enabled` are null when the body does not have the field, and when `errors` names it.
record ChangeFields(@Nullable String name, @Nullable String cron, @Nullable Boolean enabled, List<FieldError> errors) {

	private static final Set<String> FIELDS = Set.of(FieldRules.NAME, ScheduleFields.CRON, FieldRules.ENABLED);

	ChangeFields {
		errors = List.copyOf(errors);
	}

	static ChangeFields examine(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		String name = body.get(FieldRules.NAME) == null ? null : FieldRules.name(body, errors);
		String cron = body.get(ScheduleFields.CRON) == null ? null : FieldRules.text(ScheduleFields.CRON, body, errors);
		Boolean enabled = body.get(FieldRules.ENABLED) == null ? null : FieldRules.requiredEnabled(body, errors);
		FieldRules.refuseOthers(FIELDS, body, errors);
		return new ChangeFields(name, cron, enabled, errors);
	}

	static ChangeFields ofASwitch(@Nullable Boolean enabled) {
		return new ChangeFields(null, null, enabled, List.of());
	}

}
