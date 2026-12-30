package io.opencelium.core.trigger.schedule;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldRules;

/// `workflow` and `cron` are null when `errors` names them.
record PreviewFields(@Nullable String workflow, @Nullable String cron, List<FieldError> errors) {

	private static final Set<String> FIELDS = Set.of(FieldRules.WORKFLOW, ScheduleFields.CRON);

	PreviewFields {
		errors = List.copyOf(errors);
	}

	static PreviewFields examine(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		String workflow = FieldRules.text(FieldRules.WORKFLOW, body, errors);
		String cron = FieldRules.text(ScheduleFields.CRON, body, errors);
		FieldRules.refuseOthers(FIELDS, body, errors);
		return new PreviewFields(workflow, cron, errors);
	}

}
