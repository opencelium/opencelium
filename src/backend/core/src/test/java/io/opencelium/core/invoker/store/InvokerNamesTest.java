package io.opencelium.core.invoker.store;

import java.util.Locale;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.InvokerFormat;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An invoker name that the owner uses already gets {@code _} and a number: {@code GitHub_2}, then {@code GitHub_3}.
 * The name with the number has 100 characters or less, so core cuts the end of a long name and keeps the number
 * whole. A character is a Unicode code point, as in the rule of the invoker format for a name, so the cut never
 * leaves half of a character. The invoker name is not case-sensitive: the name key is the name in lower case, the same
 * in each locale.
 */
class InvokerNamesTest {

	/** A character outside the Basic Multilingual Plane: 2 Java chars, 1 code point. */
	private static final String GRINNING_FACE = new String(Character.toChars(0x1F600));

	@Test
	void numberedGivesTheNameWithAnUnderscoreAndTheNumberWhenTheNameIsShort() {
		assertThat(InvokerNames.numbered("GitHub", 2)).isEqualTo("GitHub_2");
		assertThat(InvokerNames.numbered("GitHub", 3)).isEqualTo("GitHub_3");
	}

	@Test
	void numberedAddsTheNumberAgainWhenTheNameEndsWithANumberAlready() {
		assertThat(InvokerNames.numbered("GitHub_2", 2)).isEqualTo("GitHub_2_2");
	}

	@Test
	void numberedKeepsTheWholeNameWhenTheNameWithTheNumberHasExactly100Characters() {
		String name = "d".repeat(98);

		assertThat(InvokerNames.numbered(name, 2)).isEqualTo(name + "_2").hasSize(InvokerFormat.NAME_MAX_LENGTH);
	}

	@Test
	void numberedCutsTheNameTo100CharactersWithTheNumberWhenTheNameHas100Characters() {
		String name = "d".repeat(InvokerFormat.NAME_MAX_LENGTH);

		assertThat(InvokerNames.numbered(name, 2)).isEqualTo("d".repeat(98) + "_2");
	}

	@Test
	void numberedCutsTheNameBy1CharacterWhenTheNameWithTheNumberHas101Characters() {
		assertThat(InvokerNames.numbered("d".repeat(99), 2)).isEqualTo("d".repeat(98) + "_2");
	}

	@Test
	void numberedKeepsEachDigitOfTheNumberWhenTheNumberHas3DigitsAndTheNameHas100Characters() {
		String name = "d".repeat(InvokerFormat.NAME_MAX_LENGTH);

		assertThat(InvokerNames.numbered(name, 100)).isEqualTo("d".repeat(96) + "_100");
	}

	/**
	 * The name has 100 code points and 101 chars: the 98th code point is a character of 2 chars. A cut after 98 chars
	 * would keep only the first half of it.
	 */
	@Test
	void numberedCountsACharacterOutsideTheBasicPlaneAsOneCharacterAndKeepsItWholeWhenItCutsTheName() {
		String name = "d".repeat(97) + GRINNING_FACE + "dd";
		assertThat(name.codePointCount(0, name.length())).as("the characters of the name")
			.isEqualTo(InvokerFormat.NAME_MAX_LENGTH);

		String numbered = InvokerNames.numbered(name, 2);

		assertThat(numbered).isEqualTo("d".repeat(97) + GRINNING_FACE + "_2");
		assertThat(numbered.codePointCount(0, numbered.length())).as("the characters of the name with the number")
			.isEqualTo(InvokerFormat.NAME_MAX_LENGTH);
	}

	@Test
	void nameKeyGivesOneKeyWhenTwoNamesDifferOnlyInTheCaseOfTheirLetters() {
		assertThat(InvokerNames.nameKey("GitHub")).isEqualTo("github");
		assertThat(InvokerNames.nameKey("GITHUB")).isEqualTo("github");
		assertThat(InvokerNames.nameKey("Äpfel Desk")).isEqualTo("äpfel desk");
	}

	/** In the Turkish locale, the lower case of {@code I} is the dotless {@code ı}. */
	@Test
	void nameKeyGivesTheSameKeyWhenTheDefaultLocaleIsTurkish() {
		Locale before = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));

			assertThat(InvokerNames.nameKey("INVOKER TITLE")).isEqualTo("invoker title");
		}
		finally {
			Locale.setDefault(before);
		}
	}

}
