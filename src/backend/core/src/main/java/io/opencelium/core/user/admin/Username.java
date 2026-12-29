package io.opencelium.core.user.admin;

import java.util.Objects;

record Username(String value) {

	static final int MAX_CHARACTERS = 100;

	Username {
		Objects.requireNonNull(value, "value");
		int characters = value.codePointCount(0, value.length());
		if (characters < 1 || characters > MAX_CHARACTERS) {
			throw new InvalidUsernameException(UsernameProblem.OUTSIDE_LIMITS);
		}
		value.codePoints().forEach(Username::requirePermitted);
	}

	@Override
	public String toString() {
		return "Username[value=****]";
	}

	/** {@code Character.isWhitespace} is {@code false} for a no-break space. */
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
