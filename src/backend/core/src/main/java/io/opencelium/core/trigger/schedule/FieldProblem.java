package io.opencelium.core.trigger.schedule;

enum FieldProblem {

	UNKNOWN_FIELD("unknown-field"),

	MISSING_FIELD("missing-field"),

	WRONG_TYPE("wrong-type"),

	WRONG_FORM("wrong-form");

	private final String code;

	FieldProblem(String code) {
		this.code = code;
	}

	String code() {
		return code;
	}

}
