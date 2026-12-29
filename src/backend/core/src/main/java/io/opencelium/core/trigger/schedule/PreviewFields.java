package io.opencelium.core.trigger.schedule;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/// `workflow` and `cron` are null when `errors` names them.
record PreviewFields(@Nullable String workflow, @Nullable String cron, List<FieldError> errors) {

	static final String CRON = "cron";

	private static final String WORKFLOW = "workflow";

	private static final Set<String> FIELDS = Set.of(WORKFLOW, CRON);

	PreviewFields {
		errors = List.copyOf(errors);
	}

	static PreviewFields examine(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		String workflow = text(WORKFLOW, body, errors);
		String cron = text(CRON, body, errors);
		body.keySet()
			.stream()
			.filter(field -> !FIELDS.contains(field))
			.forEach(field -> errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD)));
		return new PreviewFields(workflow, cron, errors);
	}

	private static @Nullable String text(String field, Map<String, @Nullable Object> body, List<FieldError> errors) {
		Object value = body.get(field);
		if (value instanceof String text) {
			return text;
		}
		errors.add(new FieldError(field, value == null ? FieldProblem.MISSING_FIELD : FieldProblem.WRONG_TYPE));
		return null;
	}

}
