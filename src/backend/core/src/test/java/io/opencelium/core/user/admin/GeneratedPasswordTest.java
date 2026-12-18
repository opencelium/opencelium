package io.opencelium.core.user.admin;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A generated password has 20 random characters: the letters A to Z and a to z, and the digits. Over many passwords
 * each of the 62 characters comes, and no 2 passwords are the same. The text of the value shows no password, so that a
 * log line with the value shows none. The source of the random characters is a {@link SecureRandom}, as for a real
 * password: the chance that 1,000 passwords leave out 1 of the 62 characters, or that 2 of them are the same, is too
 * small to count.
 */
class GeneratedPasswordTest {

	private static final int MANY = 1_000;

	private static final String LETTERS_AND_DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

	private final SecureRandom random = new SecureRandom();

	@Test
	void generateGivesAPasswordOf20CharactersWhenTheSourceIsASecureRandom() {
		assertThat(GeneratedPassword.generate(random).characters()).hasSize(20);
	}

	@Test
	void generateGivesOnlyUpperCaseLettersLowerCaseLettersAndDigitsWhenItGenerates1000Passwords() {
		for (int i = 0; i < MANY; i++) {
			String password = new String(GeneratedPassword.generate(random).characters());

			assertThat(password).as("a generated password").matches("[A-Za-z0-9]{20}");
		}
	}

	@Test
	void generateUsesEachUpperCaseLetterEachLowerCaseLetterAndEachDigitWhenItGenerates1000Passwords() {
		Set<Character> used = new HashSet<>();
		for (int i = 0; i < MANY; i++) {
			for (char character : GeneratedPassword.generate(random).characters()) {
				used.add(character);
			}
		}

		assertThat(used).as("the characters of %s generated passwords", MANY)
			.containsExactlyInAnyOrderElementsOf(LETTERS_AND_DIGITS.chars().mapToObj(c -> (char) c).toList());
	}

	@Test
	void generateGivesADifferentPasswordEachTimeWhenItGenerates1000Passwords() {
		Set<String> passwords = new HashSet<>();
		IntStream.range(0, MANY)
			.forEach(i -> passwords.add(new String(GeneratedPassword.generate(random).characters())));

		assertThat(passwords).as("the different passwords of %s generated passwords", MANY).hasSize(MANY);
	}

	@Test
	void toStringShowsNoPasswordWhenALogLineWritesTheValue() {
		GeneratedPassword password = GeneratedPassword.generate(random);
		String characters = new String(password.characters());

		assertThat(password.toString()).doesNotContain(characters);
	}

}
