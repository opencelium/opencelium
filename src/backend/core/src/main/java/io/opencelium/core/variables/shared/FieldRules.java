package io.opencelium.core.variables.shared;

import java.util.List;

/**
 * The rules of the fields {@code name}, {@code value} and {@code description} of a global variable, applied to a value
 * as the JSON form of a body gives it. Each method adds 1 error to the list when the value breaks a rule.
 */
public final class FieldRules {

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
		throw new UnsupportedOperationException();
	}

	/**
	 * Each JSON value, also {@code null}, in the limits of the database: 100 levels or less, where the value is the first
	 * level and each object and each list in it is 1 more, numbers with 34 digits or less and an exponent that the
	 * database keeps, and no key with the character U+0000.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives the error of a value that breaks a rule
	 */
	public static void value(Object value, List<FieldError> errors) {
		throw new UnsupportedOperationException();
	}

	/**
	 * A text of at most 1,000 characters. A JSON {@code null} is no description.
	 *
	 * @param value  the JSON form of the value; {@code null} for a JSON {@code null}
	 * @param errors the list that receives the error of a value that breaks a rule
	 * @return the description; {@code null} when there is none or when the value breaks a rule
	 */
	public static String description(Object value, List<FieldError> errors) {
		throw new UnsupportedOperationException();
	}

}
