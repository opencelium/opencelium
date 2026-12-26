package io.opencelium.core.variables.shared;

/** The rule that a field of the body of a request to a global variable breaks. */
public enum FieldProblem {

	/** A global variable has no field with the name. */
	UNKNOWN_FIELD("unknown-field"),

	/** A necessary field is not in the body. */
	MISSING_FIELD("missing-field"),

	/** The JSON type of the value is not the type of the field. */
	WRONG_TYPE("wrong-type"),

	/**
	 * The value is outside the limits of the field: a length, also of the host of an address, the number of the workflow
	 * keys or of the addresses, the levels, or the digits or the exponent of a number that the database does not keep as
	 * it is.
	 */
	OUTSIDE_LIMITS("outside-limits"),

	/** A key has a control character that the database does not keep. */
	CONTROL_CHARACTER("control-character"),

	/**
	 * The text does not have the form of the field, or a text or a key has half of a surrogate pair, which the database
	 * does not keep.
	 */
	WRONG_FORM("wrong-form"),

	/**
	 * The value of a secret is the mask that a response shows in its place. It comes from a read that the OpenCelium user
	 * sends back, so core does not take it as the new secret.
	 */
	MASK_VALUE("mask-value"),

	/** The global variable is not secret, and only a secret one can have the field with a value. */
	NOT_PERMITTED("not-permitted");

	private final String code;

	FieldProblem(String code) {
		this.code = code;
	}

	/** @return the problem code of the error response: a fixed text, never the name of the constant */
	String code() {
		return code;
	}

}
