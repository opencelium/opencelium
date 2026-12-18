package io.opencelium.core.user.admin;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The username rules: a username has 1 to 100 characters, where a character is a Unicode code point, and no whitespace
 * and no control character. A no-break space counts as whitespace. The rules permit each other character, for example
 * a letter outside ASCII, an emoji and the characters of an email. A value that breaks a rule gets an
 * {@link InvalidUsernameException} that names the broken rule, and no value gets a {@link NullPointerException}, as
 * the other value types of core. A tab and a line feed are whitespace and control characters at the same time, so
 * their case accepts each of the 2 problems.
 */
class UsernameTest {

	/** U+1F600, a character outside the Basic Multilingual Plane: 1 code point in 2 {@code char} values. */
	private static final String EMOJI = "\uD83D\uDE00";

	@Test
	void constructorKeepsTheValueWhenTheUsernameHas1Character() {
		assertThat(new Username("a").value()).isEqualTo("a");
	}

	@Test
	void constructorKeepsTheValueWhenTheUsernameHas100Characters() {
		String username = "a".repeat(100);

		assertThat(new Username(username).value()).isEqualTo(username);
	}

	@Test
	void constructorKeepsTheValueWhenTheUsernameHas100CharactersOutsideTheBasicMultilingualPlane() {
		String username = EMOJI.repeat(100);

		assertThat(new Username(username).value()).isEqualTo(username);
	}

	@ParameterizedTest
	@ValueSource(strings = { "anna.smith@example.com", "jürgen_o'neil-2", "Zoë", "李明", "+#!%&*" })
	void constructorKeepsTheValueWhenTheUsernameHasOtherCharactersThanWhitespaceAndControlCharacters(String username) {
		assertThat(new Username(username).value()).isEqualTo(username);
	}

	@Test
	void constructorThrowsInvalidUsernameExceptionOutsideLimitsWhenTheUsernameIsEmpty() {
		assertRefused("", UsernameProblem.OUTSIDE_LIMITS);
	}

	@Test
	void constructorThrowsNullPointerExceptionWhenThereIsNoUsername() {
		assertThatThrownBy(() -> new Username(null)).isExactlyInstanceOf(NullPointerException.class);
	}

	@Test
	void constructorThrowsInvalidUsernameExceptionOutsideLimitsWhenTheUsernameHas101Characters() {
		assertRefused("a".repeat(101), UsernameProblem.OUTSIDE_LIMITS);
	}

	@Test
	void constructorThrowsInvalidUsernameExceptionOutsideLimitsWhenTheUsernameHas101CharactersOutsideTheBasicMultilingualPlane() {
		assertRefused(EMOJI.repeat(101), UsernameProblem.OUTSIDE_LIMITS);
	}

	@ParameterizedTest
	@ValueSource(strings = { "anna smith", " anna", "anna ", "anna\u2003smith", "   ", "anna\u00A0smith",
			"anna\u2007smith", "anna\u202Fsmith" })
	void constructorThrowsInvalidUsernameExceptionWhitespaceWhenTheUsernameHasWhitespace(String username) {
		assertRefused(username, UsernameProblem.WHITESPACE);
	}

	@ParameterizedTest
	@ValueSource(strings = { "anna\u0000", "anna\u0007smith", "\u001Banna", "anna\u007Fsmith", "anna\u009Bsmith" })
	void constructorThrowsInvalidUsernameExceptionControlCharacterWhenTheUsernameHasAControlCharacter(String username) {
		assertRefused(username, UsernameProblem.CONTROL_CHARACTER);
	}

	@ParameterizedTest
	@ValueSource(strings = { "anna\tsmith", "anna\nsmith" })
	void constructorThrowsInvalidUsernameExceptionWhenTheUsernameHasACharacterThatIsWhitespaceAndAControlCharacter(
			String username) {
		assertThatThrownBy(() -> new Username(username)).isExactlyInstanceOf(InvalidUsernameException.class)
			.asInstanceOf(InstanceOfAssertFactories.type(InvalidUsernameException.class))
			.extracting(InvalidUsernameException::problem)
			.isIn(UsernameProblem.WHITESPACE, UsernameProblem.CONTROL_CHARACTER);
	}

	@Test
	void constructorGivesAMessageWithoutTheValueWhenTheUsernameBreaksARule() {
		String username = "anna smith";

		assertThatThrownBy(() -> new Username(username)).isExactlyInstanceOf(InvalidUsernameException.class)
			.message()
			.doesNotContain(username);
	}

	/** The constructor refuses the username with an {@link InvalidUsernameException} that names the problem. */
	private static void assertRefused(String username, UsernameProblem problem) {
		assertThatThrownBy(() -> new Username(username)).isExactlyInstanceOf(InvalidUsernameException.class)
			.asInstanceOf(InstanceOfAssertFactories.type(InvalidUsernameException.class))
			.extracting(InvalidUsernameException::problem)
			.isEqualTo(problem);
	}

}
