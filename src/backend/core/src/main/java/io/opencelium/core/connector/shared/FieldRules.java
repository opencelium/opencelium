package io.opencelium.core.connector.shared;

import java.math.BigInteger;
import java.util.List;
import java.util.OptionalLong;

/**
 * The rules of the fields {@code name}, {@code description} and {@code timeoutSeconds} of a connector, applied to a
 * value as the JSON form of a body gives it. The make and the change of the fields examine these 3 fields with these
 * rules only, so that a connector never has a value that 1 of the 2 operations refuses. Each method adds 1 error to
 * the list when the value breaks a rule, and then gives {@code null}.
 */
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

	/**
	 * A text of 1 to 100 characters without a control character; a character is a Unicode code point. A JSON
	 * {@code null} is a missing name, because a connector always has one.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives the error of a value that breaks a rule
	 * @return the connector name; {@code null} when it breaks a rule
	 */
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

	/**
	 * A text of at most 1,000 characters; a character is a Unicode code point. A JSON {@code null} is no description.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives the error of a value that breaks a rule
	 * @return the description; {@code null} when there is none or when the value breaks a rule
	 */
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

	/**
	 * A whole number from 1 to 300; a JSON number with a fraction or an exponent is no whole number. A JSON
	 * {@code null} gives the default of 30 seconds.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives the error of a value that breaks a rule
	 * @return the time limit in seconds; {@code null} when the value breaks a rule
	 */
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

	/**
	 * @return the value as a {@code long} when the JSON form gives a whole number: an integer type. A number above the
	 *         largest {@code long} is {@link Long#MAX_VALUE}, so that it is outside each limit; a floating-point number
	 *         is no whole number.
	 */
	private static OptionalLong wholeNumber(Object value) {
		return switch (value) {
			case BigInteger big -> OptionalLong.of(big.bitLength() < Long.SIZE ? big.longValue() : Long.MAX_VALUE);
			case Byte _, Short _, Integer _, Long _ -> OptionalLong.of(((Number) value).longValue());
			default -> OptionalLong.empty();
		};
	}

	/** @return {@code null}, the result of a field that breaks a rule */
	private static <T> T refuse(List<FieldError> errors, String field, FieldProblem problem) {
		errors.add(new FieldError(field, problem));
		return null;
	}

}
