package io.opencelium.core.user;

/** The password rule that a password breaks. A password breaks at most 1 of them. */
public enum PasswordProblem {

	/** The password has fewer than 12 characters, where a character is a Unicode code point. */
	TOO_SHORT,

	/** The password has more than 72 bytes in UTF-8. */
	TOO_LONG

}
