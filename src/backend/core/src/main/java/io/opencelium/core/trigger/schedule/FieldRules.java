package io.opencelium.core.trigger.schedule;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.tenant.json.StoredJson;

/// A JSON null counts as a field that the body does not have.
final class FieldRules {

	static final String WORKFLOW = "workflow";

	static final String NAME = "name";

	static final String CRON = "cron";

	static final String ENABLED = "enabled";

	static final int NAME_MAX_LENGTH = 100;

	private FieldRules() {
	}

	static @Nullable String text(String field, Map<String, @Nullable Object> body, List<FieldError> errors) {
		Object value = body.get(field);
		if (value instanceof String text) {
			return text;
		}
		errors.add(new FieldError(field, value == null ? FieldProblem.MISSING_FIELD : FieldProblem.WRONG_TYPE));
		return null;
	}

	static @Nullable String name(Map<String, @Nullable Object> body, List<FieldError> errors) {
		String name = text(NAME, body, errors);
		if (name != null && !isInTheLimits(name)) {
			errors.add(new FieldError(NAME, FieldProblem.WRONG_FORM));
			return null;
		}
		return name;
	}

	private static boolean isInTheLimits(String name) {
		return !name.isEmpty() && name.codePointCount(0, name.length()) <= NAME_MAX_LENGTH
				&& name.codePoints().noneMatch(Character::isISOControl) && StoredJson.keepsText(name);
	}

	static boolean enabled(Map<String, @Nullable Object> body, List<FieldError> errors) {
		Object value = body.get(ENABLED);
		if (value instanceof Boolean enabled) {
			return enabled;
		}
		if (value != null) {
			errors.add(new FieldError(ENABLED, FieldProblem.WRONG_TYPE));
		}
		return true;
	}

	static @Nullable Boolean requiredEnabled(Map<String, @Nullable Object> body, List<FieldError> errors) {
		Object value = body.get(ENABLED);
		if (value instanceof Boolean enabled) {
			return enabled;
		}
		errors.add(new FieldError(ENABLED, value == null ? FieldProblem.MISSING_FIELD : FieldProblem.WRONG_TYPE));
		return null;
	}

	static void refuseOthers(Set<String> known, Map<String, @Nullable Object> body, List<FieldError> errors) {
		body.keySet()
			.stream()
			.filter(field -> !known.contains(field))
			.forEach(field -> errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD)));
	}

}
