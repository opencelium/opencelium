package io.opencelium.core.connector.store;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.shared.FieldProblem;

/**
 * The rules of the body table of the make of a connector: the fields, their types and their limits. It examines each
 * field and names each field that breaks a rule, so that 1 response gives all errors of the body table. The value
 * rules for the items are not here: they need the invoker.
 */
final class BodyTable {

	static final String NAME = "name";

	static final String DESCRIPTION = "description";

	static final String INVOKER = "invoker";

	static final String TIMEOUT_SECONDS = "timeoutSeconds";

	static final String TLS_CERTIFICATE_CHECK = "tlsCertificateCheck";

	static final String VALUES = "values";

	static final int NAME_MAX_LENGTH = 100;

	static final int DESCRIPTION_MAX_LENGTH = 1_000;

	static final int TIMEOUT_MIN_SECONDS = 1;

	static final int TIMEOUT_MAX_SECONDS = 300;

	static final int DEFAULT_TIMEOUT_SECONDS = 30;

	private static final Set<String> FIELDS = Set.of(NAME, DESCRIPTION, INVOKER, TIMEOUT_SECONDS,
			TLS_CERTIFICATE_CHECK, VALUES);

	private static final int NAME_MIN_LENGTH = 1;

	private BodyTable() {
	}

	/**
	 * The result of the examination of a body. A field that breaks a rule has a {@code null} component, and the
	 * component {@code errors} names it. A field that the body does not give, or gives as a JSON {@code null}, and that
	 * is optional has its default or no value, so it breaks no rule.
	 *
	 * @param errors              1 error for each field that breaks a rule: first the fields of the body table in their
	 *                            order, then the fields that the body table does not have, in the order of the body
	 * @param name                the connector name
	 * @param description         the description; {@code null} when the body gives none
	 * @param invoker             the invoker key
	 * @param timeoutSeconds      the time limit in seconds, 30 when the body gives none
	 * @param tlsCertificateCheck the TLS certificate check, {@code true} when the body gives none
	 * @param values              the field {@code values} as the body gives it, empty when the body gives none
	 */
	record Examined(List<FieldError> errors, String name, String description, String invoker, Integer timeoutSeconds,
			Boolean tlsCertificateCheck, Map<String, ?> values) {

		/** Only the number of errors: the components hold the values of the body, which can be credentials. */
		@Override
		public String toString() {
			return "Examined[errors=" + errors.size() + "]";
		}

	}

	static Examined examine(MakeBody body) {
		Map<String, ?> fields = body.fields();
		List<FieldError> errors = new ArrayList<>();
		String name = name(fields.get(NAME), errors);
		String description = description(fields.get(DESCRIPTION), errors);
		String invoker = invoker(fields.get(INVOKER), errors);
		Integer timeoutSeconds = timeoutSeconds(fields.get(TIMEOUT_SECONDS), errors);
		Boolean tlsCertificateCheck = tlsCertificateCheck(fields.get(TLS_CERTIFICATE_CHECK), errors);
		Map<String, ?> values = values(fields.get(VALUES), errors);
		for (String field : fields.keySet()) {
			if (!FIELDS.contains(field)) {
				errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
			}
		}
		return new Examined(List.copyOf(errors), name, description, invoker, timeoutSeconds, tlsCertificateCheck,
				values);
	}

	/** A text of 1 to 100 characters without a control character; a character is a Unicode code point. */
	private static String name(Object value, List<FieldError> errors) {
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

	private static String description(Object value, List<FieldError> errors) {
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

	/** Any text: the invoker key decides whether an invoker has it. */
	private static String invoker(Object value, List<FieldError> errors) {
		if (value == null) {
			return refuse(errors, INVOKER, FieldProblem.MISSING_FIELD);
		}
		if (!(value instanceof String text)) {
			return refuse(errors, INVOKER, FieldProblem.WRONG_TYPE);
		}
		return text;
	}

	/** A whole number from 1 to 300; a JSON number with a fraction or an exponent is no whole number. */
	private static Integer timeoutSeconds(Object value, List<FieldError> errors) {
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

	private static Boolean tlsCertificateCheck(Object value, List<FieldError> errors) {
		if (value == null) {
			return Boolean.TRUE;
		}
		if (!(value instanceof Boolean check)) {
			return refuse(errors, TLS_CERTIFICATE_CHECK, FieldProblem.WRONG_TYPE);
		}
		return check;
	}

	/** A JSON object, whose item names are texts by the form of JSON. */
	@SuppressWarnings("unchecked")
	private static Map<String, ?> values(Object value, List<FieldError> errors) {
		if (value == null) {
			return Map.of();
		}
		if (!(value instanceof Map<?, ?> map) || !map.keySet().stream().allMatch(String.class::isInstance)) {
			return refuse(errors, VALUES, FieldProblem.WRONG_TYPE);
		}
		return (Map<String, ?>) map;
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

	/** @return {@code null}, the component of a field that breaks a rule */
	private static <T> T refuse(List<FieldError> errors, String field, FieldProblem problem) {
		errors.add(new FieldError(field, problem));
		return null;
	}

}
