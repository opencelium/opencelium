package io.opencelium.core.user.admin;

import java.util.Arrays;
import java.util.random.RandomGenerator;

/**
 * Must be zeroed after its last use: by {@link UserAdminService} when no response shows it, else by the serializer of
 * the response.
 */
record GeneratedPassword(char[] characters) {

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

	private static final int LENGTH = 20;

	static GeneratedPassword generate(RandomGenerator random) {
		char[] characters = new char[LENGTH];
		for (int i = 0; i < LENGTH; i++) {
			characters[i] = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
		}
		return new GeneratedPassword(characters);
	}

	void erase() {
		Arrays.fill(characters, '\0');
	}

	@Override
	public String toString() {
		return "GeneratedPassword[characters=****]";
	}

}
