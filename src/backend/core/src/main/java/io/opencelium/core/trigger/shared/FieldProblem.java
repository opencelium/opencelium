package io.opencelium.core.trigger.shared;

public enum FieldProblem {

	UNKNOWN_FIELD("unknown-field"),

	MISSING_FIELD("missing-field"),

	WRONG_TYPE("wrong-type"),

	WRONG_FORM("wrong-form");

	private final String code;

	FieldProblem(String code) {
		this.code = code;
	}

	public String code() {
		return code;
	}

}
