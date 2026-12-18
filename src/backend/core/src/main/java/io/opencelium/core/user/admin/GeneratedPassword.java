package io.opencelium.core.user.admin;

import java.util.Arrays;
import java.util.random.RandomGenerator;

/**
 * A password that core generates for an OpenCelium user: 20 random characters, each 1 of the letters A to Z and a to z
 * and the digits. The value keeps the characters in 1 array without a copy, so that the caller zeroes them after the
 * hash and after the response.
 *
 * @param characters the characters of the password
 */
record GeneratedPassword(char[] characters) {

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

	private static final int LENGTH = 20;

	/**
	 * @param random the source of the random characters
	 * @return a new generated password
	 */
	static GeneratedPassword generate(RandomGenerator random) {
		char[] characters = new char[LENGTH];
		for (int i = 0; i < LENGTH; i++) {
			characters[i] = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
		}
		return new GeneratedPassword(characters);
	}

	/** Zeroes the characters of the password. The value is not usable afterwards. */
	void erase() {
		Arrays.fill(characters, '\0');
	}

	/** Without the characters of the password. */
	@Override
	public String toString() {
		return "GeneratedPassword[characters=****]";
	}

}
