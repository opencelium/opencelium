package io.opencelium.core.user.admin;

import java.util.random.RandomGenerator;

/**
 * A password that core generates for an OpenCelium user: 20 random characters, each 1 of the letters A to Z and a to z
 * and the digits. The value keeps the characters in 1 array without a copy, so that the caller zeroes them after the
 * hash and after the response.
 *
 * @param characters the characters of the password
 */
record GeneratedPassword(char[] characters) {

	/**
	 * @param random the source of the random characters
	 * @return a new generated password
	 */
	static GeneratedPassword generate(RandomGenerator random) {
		throw new UnsupportedOperationException();
	}

	/** Without the characters of the password. */
	@Override
	public String toString() {
		throw new UnsupportedOperationException();
	}

}
