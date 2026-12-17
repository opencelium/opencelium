package io.opencelium.core.connector.shared;

/** The rule of the body table that a field of the body of a make or of a change breaks. */
public enum FieldProblem {

	/** The body table has no field with the name. */
	UNKNOWN_FIELD("unknown-field"),

	/** A necessary field is not in the body. */
	MISSING_FIELD("missing-field"),

	/** The JSON type of the value is not the type of the field. */
	WRONG_TYPE("wrong-type"),

	/** The value is outside the limits of the field: a length or a number. */
	OUTSIDE_LIMITS("outside-limits"),

	/** A text field has a control character: the connector name or the proxy username. */
	CONTROL_CHARACTER("control-character"),

	/**
	 * The text does not have the form of the field: a proxy mode that core does not know, or a proxy URL that is not
	 * the scheme {@code http}, a host name or an IP address, and a port.
	 */
	WRONG_FORM("wrong-form"),

	/** The proxy password is the mask {@code ****}, which a read shows in place of a kept proxy password. */
	MASK_VALUE("mask-value");

	private final String code;

	FieldProblem(String code) {
		this.code = code;
	}

	/** @return the problem code of the error response: a fixed text, never the name of the constant */
	String code() {
		return code;
	}

}
