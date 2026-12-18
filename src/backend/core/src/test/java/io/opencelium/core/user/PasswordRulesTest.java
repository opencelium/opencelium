package io.opencelium.core.user;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The password rules: a password has 12 characters or more, and 72 bytes or less in UTF-8. A character is a Unicode
 * code point, so a character outside the Basic Multilingual Plane counts as 1 character, although Java keeps it in 2
 * {@code char} values, and as 4 bytes. A password breaks at most 1 rule: 11 characters have at most 44 bytes. The
 * check gives the broken rule, or nothing for a password that follows the rules. It leaves the characters of the
 * password as they are, because the caller zeroes them after the hash, and no password gets a
 * {@link NullPointerException}, as the other values of core.
 */
class PasswordRulesTest {

	/** U+1F600, a character outside the Basic Multilingual Plane: 1 code point in 2 {@code char} values, 4 bytes. */
	private static final String EMOJI = "\uD83D\uDE00";

	/** U+00E4, a letter with 2 bytes in UTF-8. */
	private static final String TWO_BYTE_LETTER = "\u00E4";

	@Test
	void problemOfGivesTooShortWhenThePasswordHas11Characters() {
		assertThat(PasswordRules.problemOf("a".repeat(11).toCharArray())).contains(PasswordProblem.TOO_SHORT);
	}

	@Test
	void problemOfGivesNoProblemWhenThePasswordHas12Characters() {
		assertThat(PasswordRules.problemOf("a".repeat(12).toCharArray())).isEmpty();
	}

	@Test
	void problemOfGivesTooShortWhenThePasswordIsEmpty() {
		assertThat(PasswordRules.problemOf(new char[0])).contains(PasswordProblem.TOO_SHORT);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("passwordsOf72Bytes")
	void problemOfGivesNoProblemWhenThePasswordHasExactly72BytesInUtf8(String kind, String password) {
		assertThat(PasswordRules.problemOf(password.toCharArray())).isEmpty();
	}

	/** The name of each kind, and a password of exactly 72 bytes in UTF-8 of that kind. */
	static Stream<Arguments> passwordsOf72Bytes() {
		return Stream.of(arguments("72 characters of 1 byte", "a".repeat(72)),
				arguments("36 characters of 2 bytes", TWO_BYTE_LETTER.repeat(36)),
				arguments("18 characters of 4 bytes", EMOJI.repeat(18)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("passwordsOf73Bytes")
	void problemOfGivesTooLongWhenThePasswordHas73BytesInUtf8(String kind, String password) {
		assertThat(PasswordRules.problemOf(password.toCharArray())).contains(PasswordProblem.TOO_LONG);
	}

	/** The name of each kind, and a password of 73 bytes in UTF-8 of that kind. */
	static Stream<Arguments> passwordsOf73Bytes() {
		return Stream.of(arguments("73 characters of 1 byte", "a".repeat(73)),
				arguments("36 characters of 2 bytes and 1 of 1 byte", TWO_BYTE_LETTER.repeat(36) + "a"),
				arguments("18 characters of 4 bytes and 1 of 1 byte", EMOJI.repeat(18) + "a"));
	}

	@Test
	void problemOfGivesTooLongWhenThePasswordHas37CharactersOf2Bytes() {
		char[] password = TWO_BYTE_LETTER.repeat(37).toCharArray();
		assertThat(password).as("the char values of the password").hasSize(37);

		assertThat(PasswordRules.problemOf(password)).contains(PasswordProblem.TOO_LONG);
	}

	@Test
	void problemOfGivesNoProblemWhenThePasswordHas12CharactersOutsideTheBasicMultilingualPlane() {
		char[] password = EMOJI.repeat(12).toCharArray();
		assertThat(password).as("the char values of the password").hasSize(24);

		assertThat(PasswordRules.problemOf(password)).isEmpty();
	}

	@Test
	void problemOfGivesTooShortWhenThePasswordHas11CharactersOutsideTheBasicMultilingualPlane() {
		char[] password = EMOJI.repeat(11).toCharArray();
		assertThat(password).as("the char values of the password").hasSize(22);

		assertThat(PasswordRules.problemOf(password)).contains(PasswordProblem.TOO_SHORT);
	}

	@Test
	void problemOfGivesTooShortWhenThePasswordHas12CharValuesThatAre11Characters() {
		char[] password = ("a".repeat(10) + EMOJI).toCharArray();
		assertThat(password).as("the char values of the password").hasSize(12);

		assertThat(PasswordRules.problemOf(password)).contains(PasswordProblem.TOO_SHORT);
	}

	@Test
	void problemOfThrowsNullPointerExceptionWhenThereIsNoPassword() {
		assertThatThrownBy(() -> PasswordRules.problemOf(null)).isExactlyInstanceOf(NullPointerException.class);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("passwordsOfEachResult")
	void problemOfLeavesTheCharactersOfThePasswordAsTheyAreWhenItExaminesThem(String kind, String password) {
		char[] characters = password.toCharArray();

		PasswordRules.problemOf(characters);

		assertThat(characters).as("the characters after the check").containsExactly(password.toCharArray());
	}

	/** The name of each result, and a password with that result. */
	static Stream<Arguments> passwordsOfEachResult() {
		return Stream.of(arguments("no problem", "Correct-Horse-" + EMOJI + TWO_BYTE_LETTER),
				arguments("too short", "short" + EMOJI), arguments("too long", TWO_BYTE_LETTER.repeat(37)));
	}

}
