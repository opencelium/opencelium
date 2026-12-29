package io.opencelium.core.variables.shared;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import io.opencelium.core.tenant.json.StoredJson;

public final class FieldRules {

	public static final String NAME = "name";

	public static final String VALUE = "value";

	public static final String DESCRIPTION = "description";

	public static final String WORKFLOWS = "workflows";

	public static final String SECRET = "secret";

	public static final String ADDRESSES = "addresses";

	/** No secret can have this text: an HTTP client that sends a read back must not replace the secret with it. */
	public static final String SECRET_MASK = "****";

	public static final int NAME_MAX_LENGTH = 100;

	public static final int VALUE_MAX_LEVELS = ValueLimits.MAX_LEVELS;

	public static final int VALUE_MAX_DIGITS = StoredJson.MAX_DIGITS;

	public static final int DESCRIPTION_MAX_LENGTH = 1_000;

	private static final Set<String> FIELDS = Set.of(NAME, VALUE, DESCRIPTION, WORKFLOWS, SECRET, ADDRESSES);

	private static final Pattern NAME_FORM = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");

	private FieldRules() {
	}

	public static String name(Object value, List<FieldError> errors) {
		if (value == null) {
			return refuse(errors, NAME, FieldProblem.MISSING_FIELD);
		}
		if (!(value instanceof String text)) {
			return refuse(errors, NAME, FieldProblem.WRONG_TYPE);
		}
		if (text.isEmpty() || text.codePointCount(0, text.length()) > NAME_MAX_LENGTH) {
			return refuse(errors, NAME, FieldProblem.OUTSIDE_LIMITS);
		}
		if (!NAME_FORM.matcher(text).matches()) {
			return refuse(errors, NAME, FieldProblem.WRONG_FORM);
		}
		return text;
	}

	public static void value(Object value, List<FieldError> errors) {
		ValueLimits.firstProblem(value).ifPresent(problem -> refuse(errors, VALUE, problem));
	}

	public static void value(Object value, boolean secret, List<FieldError> errors) {
		if (!secret) {
			value(value, errors);
		}
		else if (!(value instanceof String text)) {
			refuse(errors, VALUE, FieldProblem.WRONG_TYPE);
		}
		else if (text.isEmpty()) {
			refuse(errors, VALUE, FieldProblem.OUTSIDE_LIMITS);
		}
		else if (text.equals(SECRET_MASK)) {
			refuse(errors, VALUE, FieldProblem.MASK_VALUE);
		}
		else if (!StoredJson.keepsText(text)) {
			refuse(errors, VALUE, FieldProblem.WRONG_FORM);
		}
	}

	public static String description(Object value, List<FieldError> errors) {
		if (value == null) {
			return null;
		}
		if (!(value instanceof String text)) {
			return refuse(errors, DESCRIPTION, FieldProblem.WRONG_TYPE);
		}
		if (text.codePointCount(0, text.length()) > DESCRIPTION_MAX_LENGTH) {
			return refuse(errors, DESCRIPTION, FieldProblem.OUTSIDE_LIMITS);
		}
		if (!StoredJson.keepsText(text)) {
			return refuse(errors, DESCRIPTION, FieldProblem.WRONG_FORM);
		}
		return text;
	}

	public static Optional<Boolean> secret(Object value, List<FieldError> errors) {
		return switch (value) {
			case null -> Optional.of(false);
			case Boolean secret -> Optional.of(secret);
			default -> {
				refuse(errors, SECRET, FieldProblem.WRONG_TYPE);
				yield Optional.empty();
			}
		};
	}

	public static void unknownFields(Set<String> fields, List<FieldError> errors) {
		fields.stream()
			.filter(field -> !FIELDS.contains(field))
			.forEach(field -> errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD)));
	}

	private static String refuse(List<FieldError> errors, String field, FieldProblem problem) {
		errors.add(new FieldError(field, problem));
		return null;
	}

}
