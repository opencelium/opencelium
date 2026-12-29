package io.opencelium.core.user.admin;

enum FieldProblem {

	MISSING_FIELD("missing-field"),

	OUTSIDE_LIMITS("outside-limits"),

	WHITESPACE("whitespace"),

	CONTROL_CHARACTER("control-character"),

	WRONG_FORM("wrong-form"),

	UNKNOWN_ROLE("unknown-role");

	private final String code;

	FieldProblem(String code) {
		this.code = code;
	}

	String code() {
		return code;
	}

	static FieldProblem of(UsernameProblem problem) {
		return switch (problem) {
			case OUTSIDE_LIMITS -> OUTSIDE_LIMITS;
			case WHITESPACE -> WHITESPACE;
			case CONTROL_CHARACTER -> CONTROL_CHARACTER;
		};
	}

}
