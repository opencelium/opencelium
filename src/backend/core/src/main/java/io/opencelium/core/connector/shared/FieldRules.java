package io.opencelium.core.connector.shared;

import java.math.BigInteger;
import java.util.List;
import java.util.OptionalLong;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;

public final class FieldRules {

	public static final String NAME = "name";

	public static final String DESCRIPTION = "description";

	public static final String TIMEOUT_SECONDS = "timeoutSeconds";

	public static final int NAME_MAX_LENGTH = 100;

	public static final int DESCRIPTION_MAX_LENGTH = 1_000;

	public static final int TIMEOUT_MIN_SECONDS = 1;

	public static final int TIMEOUT_MAX_SECONDS = 300;

	public static final int DEFAULT_TIMEOUT_SECONDS = 30;

	private static final int NAME_MIN_LENGTH = 1;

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

	public static Integer timeoutSeconds(Object value, List<FieldError> errors) {
		if (value == null) {
			return DEFAULT_TIMEOUT_SECONDS;
		}
		OptionalLong seconds = wholeNumber(value);
		if (seconds.isEmpty()) {
			return refuse(errors, TIMEOUT_SECONDS, FieldProblem.WRONG_TYPE);
		}
		if (seconds.getAsLong() < TIMEOUT_MIN_SECONDS || seconds.getAsLong() > TIMEOUT_MAX_SECONDS) {
			return refuse(errors, TIMEOUT_SECONDS, FieldProblem.OUTSIDE_LIMITS);
		}
		return (int) seconds.getAsLong();
	}

	public static @Nullable ConnectorLimits limits(@Nullable Object value, List<FieldError> errors) {
		throw new UnsupportedOperationException();
	}

	private static OptionalLong wholeNumber(Object value) {
		return switch (value) {
			case BigInteger big -> OptionalLong.of(big.bitLength() < Long.SIZE ? big.longValue() : Long.MAX_VALUE);
			case Byte _, Short _, Integer _, Long _ -> OptionalLong.of(((Number) value).longValue());
			default -> OptionalLong.empty();
		};
	}

	private static <T> T refuse(List<FieldError> errors, String field, FieldProblem problem) {
		errors.add(new FieldError(field, problem));
		return null;
	}

}
