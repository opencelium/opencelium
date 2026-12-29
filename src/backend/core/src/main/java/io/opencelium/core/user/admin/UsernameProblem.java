package io.opencelium.core.user.admin;

enum UsernameProblem {

	OUTSIDE_LIMITS("outside-limits"),

	WHITESPACE("whitespace"),

	CONTROL_CHARACTER("control-character");

	private final String code;

	UsernameProblem(String code) {
		this.code = code;
	}

	String code() {
		return code;
	}

}
