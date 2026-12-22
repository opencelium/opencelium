package io.opencelium.core.workflow.rules;

/**
 * The codes of the check of a workflow, each with 1 fixed message. An HTTP client compares the code and never the
 * message, so a code does not change. A message holds no value of a node, because a value can be a credential.
 */
public enum CheckCode {

	/** The object has no field with this name. */
	UNKNOWN_FIELD,

	/** A necessary field is not in its object. */
	MISSING_FIELD,

	/** The JSON type of the value is not the type of the field. */
	WRONG_TYPE,

	/** The value is outside a limit: a length, a number, a count, the digits of a number or the levels of the draft. */
	OUTSIDE_LIMITS,

	/** A text or a key has a control character that it must not have. */
	CONTROL_CHARACTER,

	/** The value is not one of the values, or does not have the form, that the field permits. */
	INVALID_VALUE,

	/** The alias of a node does not have the form of an alias, or it is a reserved word. */
	INVALID_ALIAS,

	/** A key starts with {@code $oc_} and is not the key of an expression. */
	UNKNOWN_MARKER;

	/** @return the code of the response: a fixed text, never the name of the constant */
	public String code() {
		throw new UnsupportedOperationException("The codes of the check are not implemented yet.");
	}

	/** @return the fixed message of the code */
	public String message() {
		throw new UnsupportedOperationException("The messages of the check are not implemented yet.");
	}

}
