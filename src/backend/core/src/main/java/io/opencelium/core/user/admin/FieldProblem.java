package io.opencelium.core.user.admin;

/**
 * The rule that a field of the body of a make or of a change breaks, with the problem code of the error response.
 */
enum FieldProblem {

	/** The body has no value for a field that it must have. */
	MISSING_FIELD("missing-field"),

	/** The value has fewer or more characters than the rule permits. */
	OUTSIDE_LIMITS("outside-limits"),

	/** The value has a whitespace character. */
	WHITESPACE("whitespace"),

	/** The value has a control character. */
	CONTROL_CHARACTER("control-character"),

	/** The value has not the form of the field, for example an email without the character {@code @}. */
	WRONG_FORM("wrong-form"),

	/** The list of roles has a role that core does not have. */
	UNKNOWN_ROLE("unknown-role");

	private final String code;

	FieldProblem(String code) {
		this.code = code;
	}

	/** @return the problem code of the error response: a fixed text, never the name of the constant */
	String code() {
		return code;
	}

	/** @return the problem of the field of the same rule for a username that breaks a username rule */
	static FieldProblem of(UsernameProblem problem) {
		return switch (problem) {
			case OUTSIDE_LIMITS -> OUTSIDE_LIMITS;
			case WHITESPACE -> WHITESPACE;
			case CONTROL_CHARACTER -> CONTROL_CHARACTER;
		};
	}

}
