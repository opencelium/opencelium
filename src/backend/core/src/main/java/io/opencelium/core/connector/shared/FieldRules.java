package io.opencelium.core.connector.shared;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;

public final class FieldRules {

	public static final String NAME = "name";

	public static final String DESCRIPTION = "description";

	public static final String TIMEOUT_SECONDS = "timeoutSeconds";

	public static final String LIMITS = "limits";

	public static final int NAME_MAX_LENGTH = 100;

	public static final int DESCRIPTION_MAX_LENGTH = 1_000;

	public static final int TIMEOUT_MIN_SECONDS = 1;

	public static final int TIMEOUT_MAX_SECONDS = 300;

	public static final int DEFAULT_TIMEOUT_SECONDS = 30;

	private static final int NAME_MIN_LENGTH = 1;

	private static final String MAX_PARALLEL_REQUESTS = "maxParallelRequests";

	private static final String PACE = "pace";

	private static final String REQUESTS = "requests";

	private static final String SECONDS = "seconds";

	private static final Set<String> LIMITS_FIELDS = Set.of(MAX_PARALLEL_REQUESTS, PACE);

	private static final Set<String> PACE_FIELDS = Set.of(REQUESTS, SECONDS);

	private FieldRules() {
	}

	public static String name(Object value, List<FieldError> errors) {
		if (value == null) {
			return refuse(errors, NAME, FieldProblem.MISSING_FIELD);
		}
		if (!(value instanceof String text)) {
			return refuse(errors, NAME, FieldProblem.WRONG_TYPE);
		}
		int length = text.codePointCount(0, text.length());
		if (length < NAME_MIN_LENGTH || length > NAME_MAX_LENGTH) {
			return refuse(errors, NAME, FieldProblem.OUTSIDE_LIMITS);
		}
		if (text.codePoints().anyMatch(Character::isISOControl)) {
			return refuse(errors, NAME, FieldProblem.CONTROL_CHARACTER);
		}
		return text;
	}

	/** {@code null} for no description and for a value that breaks a rule: only {@code errors} tells them apart. */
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
		return text;
	}

	public static @Nullable Integer timeoutSeconds(@Nullable Object value, List<FieldError> errors) {
		if (value == null) {
			return DEFAULT_TIMEOUT_SECONDS;
		}
		return numberWithin(value, TIMEOUT_SECONDS, TIMEOUT_MIN_SECONDS, TIMEOUT_MAX_SECONDS, errors);
	}

	/** {@code null} for no limits and for a value that breaks a rule: only {@code errors} tells them apart. */
	public static @Nullable ConnectorLimits limits(@Nullable Object value, List<FieldError> errors) {
		if (value == null) {
			return null;
		}
		if (!(value instanceof Map<?, ?> fields)) {
			return refuse(errors, LIMITS, FieldProblem.WRONG_TYPE);
		}
		List<FieldError> found = new ArrayList<>();
		Object parallel = fields.get(MAX_PARALLEL_REQUESTS);
		Integer maxParallelRequests = parallel == null ? null
				: numberWithin(parallel, LIMITS + "." + MAX_PARALLEL_REQUESTS, ConnectorLimits.MIN_NUMBER,
						ConnectorLimits.MAX_PARALLEL_REQUESTS, found);
		Pace pace = pace(fields.get(PACE), found);
		refuseUnknown(fields, LIMITS_FIELDS, LIMITS, found);
		if (found.isEmpty() && maxParallelRequests == null && pace == null) {
			return refuse(errors, LIMITS, FieldProblem.MISSING_FIELD);
		}
		errors.addAll(found);
		return found.isEmpty() ? new ConnectorLimits(maxParallelRequests, pace) : null;
	}

	private static @Nullable Pace pace(@Nullable Object value, List<FieldError> errors) {
		if (value == null) {
			return null;
		}
		String name = LIMITS + "." + PACE;
		if (!(value instanceof Map<?, ?> fields)) {
			return refuse(errors, name, FieldProblem.WRONG_TYPE);
		}
		Integer requests = necessaryNumber(fields.get(REQUESTS), name + "." + REQUESTS, Pace.MAX_REQUESTS, errors);
		Integer seconds = necessaryNumber(fields.get(SECONDS), name + "." + SECONDS, Pace.MAX_SECONDS, errors);
		refuseUnknown(fields, PACE_FIELDS, name, errors);
		return requests == null || seconds == null ? null : new Pace(requests, seconds);
	}

	private static @Nullable Integer necessaryNumber(@Nullable Object value, String field, int max,
			List<FieldError> errors) {
		if (value == null) {
			return refuse(errors, field, FieldProblem.MISSING_FIELD);
		}
		return numberWithin(value, field, ConnectorLimits.MIN_NUMBER, max, errors);
	}

	private static @Nullable Integer numberWithin(Object value, String field, int min, int max, List<FieldError> errors) {
		OptionalLong number = wholeNumber(value);
		if (number.isEmpty()) {
			return refuse(errors, field, FieldProblem.WRONG_TYPE);
		}
		if (number.getAsLong() < min || number.getAsLong() > max) {
			return refuse(errors, field, FieldProblem.OUTSIDE_LIMITS);
		}
		return (int) number.getAsLong();
	}

	private static void refuseUnknown(Map<?, ?> fields, Set<String> known, String parent, List<FieldError> errors) {
		for (Object field : fields.keySet()) {
			if (!known.contains(field)) {
				errors.add(new FieldError(parent + "." + field, FieldProblem.UNKNOWN_FIELD));
			}
		}
	}

	private static OptionalLong wholeNumber(Object value) {
		return switch (value) {
			case BigInteger big -> OptionalLong.of(big.bitLength() < Long.SIZE ? big.longValue() : Long.MAX_VALUE);
			case Byte _, Short _, Integer _, Long _ -> OptionalLong.of(((Number) value).longValue());
			default -> OptionalLong.empty();
		};
	}

	private static <T> @Nullable T refuse(List<FieldError> errors, String field, FieldProblem problem) {
		errors.add(new FieldError(field, problem));
		return null;
	}

}
