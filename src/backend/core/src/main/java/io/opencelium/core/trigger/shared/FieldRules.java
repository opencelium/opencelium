package io.opencelium.core.trigger.shared;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.tenant.json.StoredJson;

/// A JSON null counts as a field that the body does not have.
public final class FieldRules {

	public static final String WORKFLOW = "workflow";

	public static final String NAME = "name";

	public static final String ENABLED = "enabled";

	public static final int NAME_MAX_LENGTH = 100;

	private FieldRules() {
	}

	public static @Nullable String text(String field, Map<String, @Nullable Object> body, List<FieldError> errors) {
		Object value = body.get(field);
		if (value instanceof String text) {
			return text;
		}
		errors.add(new FieldError(field, value == null ? FieldProblem.MISSING_FIELD : FieldProblem.WRONG_TYPE));
		return null;
	}

	public static <T> @Nullable T textAs(Function<String, Optional<T>> type, String field,
			Map<String, @Nullable Object> body, List<FieldError> errors) {
		String text = text(field, body, errors);
		if (text == null) {
			return null;
		}
		Optional<T> value = type.apply(text);
		if (value.isEmpty()) {
			errors.add(new FieldError(field, FieldProblem.WRONG_FORM));
		}
		return value.orElse(null);
	}

	public static @Nullable String name(Map<String, @Nullable Object> body, List<FieldError> errors) {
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

	public static boolean enabled(Map<String, @Nullable Object> body, List<FieldError> errors) {
		return truthValue(ENABLED, true, body, errors);
	}

	public static boolean truthValue(String field, boolean withoutTheField, Map<String, @Nullable Object> body,
			List<FieldError> errors) {
		Object value = body.get(field);
		if (value instanceof Boolean truth) {
			return truth;
		}
		if (value != null) {
			errors.add(new FieldError(field, FieldProblem.WRONG_TYPE));
		}
		return withoutTheField;
	}

	public static @Nullable Boolean requiredEnabled(Map<String, @Nullable Object> body, List<FieldError> errors) {
		Object value = body.get(ENABLED);
		if (value instanceof Boolean enabled) {
			return enabled;
		}
		errors.add(new FieldError(ENABLED, value == null ? FieldProblem.MISSING_FIELD : FieldProblem.WRONG_TYPE));
		return null;
	}

	public static void refuseOthers(Set<String> known, Map<String, @Nullable Object> body, List<FieldError> errors) {
		body.keySet()
			.stream()
			.filter(field -> !known.contains(field))
			.forEach(field -> errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD)));
	}

}
