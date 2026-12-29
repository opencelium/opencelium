package io.opencelium.core.user;

import java.util.Objects;
import java.util.Optional;

public final class PasswordRules {

	public static final int MIN_CHARACTERS = 12;

	/** The most that BCrypt reads: its encoder throws an exception for a longer password. */
	public static final int MAX_UTF8_BYTES = 72;

	private PasswordRules() {
	}

	public static Optional<PasswordProblem> problemOf(char[] password) {
		Objects.requireNonNull(password, "password");
		int characters = 0;
		int bytes = 0;
		int index = 0;
		while (index < password.length) {
			int codePoint = Character.codePointAt(password, index);
			index += Character.charCount(codePoint);
			characters++;
			bytes += utf8Length(codePoint);
		}
		if (characters < MIN_CHARACTERS) {
			return Optional.of(PasswordProblem.TOO_SHORT);
		}
		return bytes > MAX_UTF8_BYTES ? Optional.of(PasswordProblem.TOO_LONG) : Optional.empty();
	}

	private static int utf8Length(int codePoint) {
		if (codePoint < 0x80) {
			return 1;
		}
		if (codePoint < 0x800) {
			return 2;
		}
		return codePoint < 0x10000 ? 3 : 4;
	}

}
