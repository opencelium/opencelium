package io.opencelium.core.variables.shared;

public enum FieldProblem {

	UNKNOWN_FIELD("unknown-field"),

	MISSING_FIELD("missing-field"),

	WRONG_TYPE("wrong-type"),

	OUTSIDE_LIMITS("outside-limits"),

	CONTROL_CHARACTER("control-character"),

	WRONG_FORM("wrong-form"),

	MASK_VALUE("mask-value"),

	NOT_PERMITTED("not-permitted");

	private final String code;

	FieldProblem(String code) {
		this.code = code;
	}

	String code() {
		return code;
	}

}
