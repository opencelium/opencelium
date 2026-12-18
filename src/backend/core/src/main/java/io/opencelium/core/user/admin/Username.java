package io.opencelium.core.user.admin;

import java.util.Objects;

/**
 * The username of an OpenCelium user that an admin makes. It follows the username rules: 1 to 100 characters, where a
 * character is a Unicode code point, and no whitespace and no control character. A no-break space counts as
 * whitespace. Each other character is permitted, for example a letter outside ASCII or the characters of an email. The
 * constructor throws a {@link NullPointerException} for {@code null} and an {@link InvalidUsernameException} with the
 * broken rule for a value that breaks a username rule; the message does not repeat the value.
 *
 * @param value the username
 */
record Username(String value) {

	/** The most characters of a username. */
	static final int MAX_CHARACTERS = 100;

	Username {
		Objects.requireNonNull(value, "value");
		int characters = value.codePointCount(0, value.length());
		if (characters < 1 || characters > MAX_CHARACTERS) {
			throw new InvalidUsernameException(UsernameProblem.OUTSIDE_LIMITS);
		}
		value.codePoints().forEach(Username::requirePermitted);
	}

	/** Without the value: a username can be an email, and Spring writes a body to the log. */
	@Override
	public String toString() {
		return "Username[value=****]";
	}

	/** Whether the code point is whitespace: each space separator counts, also the no-break spaces. */
	static boolean isWhitespace(int codePoint) {
		return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
	}

	private static void requirePermitted(int codePoint) {
		if (isWhitespace(codePoint)) {
			throw new InvalidUsernameException(UsernameProblem.WHITESPACE);
		}
		if (Character.isISOControl(codePoint)) {
			throw new InvalidUsernameException(UsernameProblem.CONTROL_CHARACTER);
		}
	}

}
