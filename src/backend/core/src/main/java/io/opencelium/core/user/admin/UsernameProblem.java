package io.opencelium.core.user.admin;

/** The username rule that a username breaks, with the problem code of the error response. */
enum UsernameProblem {

	/** The username has no character or more than 100; a character is a Unicode code point. */
	OUTSIDE_LIMITS("outside-limits"),

	/** The username has a whitespace character, also a no-break space. */
	WHITESPACE("whitespace"),

	/** The username has a control character. */
	CONTROL_CHARACTER("control-character");

	private final String code;

	UsernameProblem(String code) {
		this.code = code;
	}

	/** @return the problem code of the error response: a fixed text, never the name of the constant */
	String code() {
		return code;
	}

}
