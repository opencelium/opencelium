package io.opencelium.core.workflow.rules;

/**
 * The codes of the check of a workflow, each with 1 fixed message. An HTTP client compares the code and never the
 * message, so a code does not change. A message holds no value of a node, because a value can be a credential.
 */
public enum CheckCode {

	/** The object has no field with this name. */
	UNKNOWN_FIELD("unknown-field", "The object has no field with this name."),

	/** A necessary field is not in its object. A field with {@code null} is in its object, with a wrong type. */
	MISSING_FIELD("missing-field", "A necessary field is missing."),

	/** The JSON type of the value is not the type of the field. */
	WRONG_TYPE("wrong-type", "The JSON type of the value is not the type of the field."),

	/** The value is outside a limit: a length, a number, a count, the digits of a number or the levels of the draft. */
	OUTSIDE_LIMITS("outside-limits", "The value is outside a limit: its length, its number, its count, the digits or"
			+ " the exponent of a number, or the levels of the draft."),

	/** A text or a key has a control character that it must not have. */
	CONTROL_CHARACTER("control-character", "The text or the key has a control character that it must not have."),

	/** The value is not one of the values, or does not have the form, that the field permits. */
	INVALID_VALUE("invalid-value", "The value is not one of the values of the field, or it does not have the form of"
			+ " the field."),

	/** The alias of a node does not have the form of an alias, or it is a reserved word. */
	INVALID_ALIAS("invalid-alias", "An alias has 1 to " + Alias.MAX_LENGTH + " characters: first a letter, and then"
			+ " letters, digits, _ and -. The words " + Alias.GLOBAL + " and " + Alias.WEBHOOK + " are reserved."),

	/** A key starts with {@code $oc_} and is not the key of an expression. */
	UNKNOWN_MARKER("unknown-marker", "A key that starts with " + ExpressionRules.MARKER_START + " can only be "
			+ ExpressionRules.EXPRESSION + ", the key of an expression.");

	private final String code;

	private final String message;

	CheckCode(String code, String message) {
		this.code = code;
		this.message = message;
	}

	/** @return the code of the response: a fixed text, never the name of the constant */
	public String code() {
		return code;
	}

	/** @return the fixed message of the code */
	public String message() {
		return message;
	}

}
