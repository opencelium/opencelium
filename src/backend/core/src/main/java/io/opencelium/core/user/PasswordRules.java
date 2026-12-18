package io.opencelium.core.user;

import java.util.Objects;
import java.util.Optional;

/**
 * The password rules of a password that an OpenCelium user chooses: {@value #MIN_CHARACTERS} characters or more, and
 * {@value #MAX_UTF8_BYTES} bytes or less in UTF-8. A character is a Unicode code point, so a character outside the
 * Basic Multilingual Plane, for example an emoji, counts as 1 character and as 4 bytes. The byte limit is the most
 * that the password hash reads: the hash of a longer password would ignore its end. The rules examine the password in
 * the array of the caller: they make no copy as a text and do not change the array, so that the caller zeroes it after
 * the hash.
 */
public final class PasswordRules {

	/** The fewest characters of a password, where a character is a Unicode code point. */
	public static final int MIN_CHARACTERS = 12;

	/** The most bytes of a password in UTF-8: the most that the password hash reads. */
	public static final int MAX_UTF8_BYTES = 72;

	private PasswordRules() {
	}

	/**
	 * @param password the characters of the password; the method does not change them
	 * @return the rule that the password breaks, or empty when it follows the password rules
	 * @throws NullPointerException when there is no password
	 */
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

	/**
	 * The bytes that UTF-8 needs for the code point. An unpaired surrogate is no character that UTF-8 can write, and it
	 * counts as 3 bytes, so that the count of such a password is never lower than the bytes that the hash reads.
	 */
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
