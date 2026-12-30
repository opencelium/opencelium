package io.opencelium.core.trigger.schedule;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;
import io.opencelium.core.trigger.shared.FieldRules;

/// `keys` is empty when `errors` names it. `enabled` is null for a delete, and when `errors` names it.
record ScheduleKeys(List<String> keys, @Nullable Boolean enabled, List<FieldError> errors) {

	static final int MAX_KEYS = 100;

	private static final String KEYS = "keys";

	private static final Set<String> FIELDS_OF_A_SWITCH = Set.of(KEYS, FieldRules.ENABLED);

	private static final Set<String> FIELDS_OF_A_DELETE = Set.of(KEYS);

	ScheduleKeys {
		keys = List.copyOf(keys);
		errors = List.copyOf(errors);
	}

	static ScheduleKeys examineSwitch(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		List<String> keys = keys(body, errors);
		Boolean enabled = FieldRules.requiredEnabled(body, errors);
		FieldRules.refuseOthers(FIELDS_OF_A_SWITCH, body, errors);
		return new ScheduleKeys(keys, enabled, errors);
	}

	static ScheduleKeys examineDelete(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		List<String> keys = keys(body, errors);
		FieldRules.refuseOthers(FIELDS_OF_A_DELETE, body, errors);
		return new ScheduleKeys(keys, null, errors);
	}

	private static List<String> keys(Map<String, @Nullable Object> body, List<FieldError> errors) {
		Object value = body.get(KEYS);
		if (value == null) {
			errors.add(new FieldError(KEYS, FieldProblem.MISSING_FIELD));
			return List.of();
		}
		if (!(value instanceof List<?> entries) || !entries.stream().allMatch(String.class::isInstance)) {
			errors.add(new FieldError(KEYS, FieldProblem.WRONG_TYPE));
			return List.of();
		}
		List<String> keys = entries.stream().map(String.class::cast).distinct().toList();
		if (keys.isEmpty() || keys.size() > MAX_KEYS) {
			errors.add(new FieldError(KEYS, FieldProblem.WRONG_FORM));
			return List.of();
		}
		return keys;
	}

}
