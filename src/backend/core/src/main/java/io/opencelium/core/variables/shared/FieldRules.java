package io.opencelium.core.variables.shared;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import io.opencelium.core.tenant.json.StoredJson;

/**
 * The rules of the fields {@code name}, {@code value}, {@code description} and {@code secret} of a global variable,
 * applied to a value as the JSON form of a body gives it, and the rule that a global variable has only these fields,
 * {@code workflows} and {@code addresses}. The rules of these 2 are in {@link WorkflowLimitRules} and in
 * {@link AddressRules}. Each method adds 1 error to the list for each field that breaks a rule.
 */
public final class FieldRules {

	public static final String NAME = "name";

	public static final String VALUE = "value";

	public static final String DESCRIPTION = "description";

	public static final String WORKFLOWS = "workflows";

	public static final String SECRET = "secret";

	public static final String ADDRESSES = "addresses";

	/** The text that each response shows in place of the value of a secret global variable. No secret has this text. */
	public static final String SECRET_MASK = "****";

	public static final int NAME_MAX_LENGTH = 100;

	public static final int VALUE_MAX_LEVELS = ValueLimits.MAX_LEVELS;

	public static final int VALUE_MAX_DIGITS = StoredJson.MAX_DIGITS;

	public static final int DESCRIPTION_MAX_LENGTH = 1_000;

	private static final Set<String> FIELDS = Set.of(NAME, VALUE, DESCRIPTION, WORKFLOWS, SECRET, ADDRESSES);

	private static final Pattern NAME_FORM = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");

	private FieldRules() {
	}

	/**
	 * The form of an ID of an invoker: 1 to 100 characters, an ASCII letter first, and then only ASCII letters, digits,
	 * {@code _} and {@code -}. A JSON {@code null} is a missing name, because a global variable always has one.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives the error of a value that breaks a rule
	 * @return the name; {@code null} when it breaks a rule
	 */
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

	/**
	 * Each JSON value, also {@code null}, in the limits of the database: 100 levels or less, where the value is the
	 * first level and each object and each list in it is 1 more, only numbers that the database keeps as they are
	 * (34 digits or less, and an exponent that changes no digit), no text and no key with half of a surrogate pair, and
	 * no key with the character U+0000. So a read always gives the value as the body gave it.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives the error of a value that breaks a rule
	 */
	public static void value(Object value, List<FieldError> errors) {
		ValueLimits.firstProblem(value).ifPresent(problem -> refuse(errors, VALUE, problem));
	}

	/**
	 * The rule of the value for the kind of the global variable. The value of a global variable that is not secret has the
	 * rule of {@link #value(Object, List)}. The value of a secret one is a text of 1 character or more without half of a
	 * surrogate pair, which the UTF-8 bytes of the secret cannot keep, and it is not {@value #SECRET_MASK}.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param secret {@code true} for a secret global variable
	 * @param errors the list that receives the error of a value that breaks a rule
	 */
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

	/**
	 * A text of at most 1,000 characters without half of a surrogate pair, which the database cannot keep; a character
	 * is a Unicode code point. A JSON {@code null} is no description.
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
		if (!StoredJson.keepsText(text)) {
			return refuse(errors, DESCRIPTION, FieldProblem.WRONG_FORM);
		}
		return text;
	}

	/**
	 * A boolean: {@code true} for a secret global variable. A JSON {@code null} gives the default {@code false}.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives the error of a value that breaks a rule
	 * @return if the global variable is secret; nothing when the value breaks a rule, because core then does not know
	 *         which rules the value and the addresses have
	 */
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

	/**
	 * Each field of a body that a global variable does not have breaks this rule, also with a JSON {@code null}.
	 *
	 * @param fields the names of the fields of a body
	 * @param errors the list that receives 1 error for each unknown field, in the order of the names
	 */
	public static void unknownFields(Set<String> fields, List<FieldError> errors) {
		fields.stream()
			.filter(field -> !FIELDS.contains(field))
			.forEach(field -> errors.add(new FieldError(field, FieldProblem.UNKNOWN_FIELD)));
	}

	/** @return {@code null}, the result of a field that breaks a rule */
	private static String refuse(List<FieldError> errors, String field, FieldProblem problem) {
		errors.add(new FieldError(field, problem));
		return null;
	}

}
