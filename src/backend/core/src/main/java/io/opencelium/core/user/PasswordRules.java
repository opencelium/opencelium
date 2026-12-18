package io.opencelium.core.user;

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
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
