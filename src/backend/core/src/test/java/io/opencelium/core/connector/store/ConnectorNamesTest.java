package io.opencelium.core.connector.store;

import org.junit.jupiter.api.Test;

import io.opencelium.core.connector.shared.FieldRules;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A connector that moves to a new owner who has its connector name already gets {@code _} and a number:
 * {@code GitHub_2}, then {@code GitHub_3}. The name with the number is a valid connector name, so it has 100 characters
 * or less: core cuts the end of a long name and keeps the number whole. A character is a Unicode code point, as in the
 * rule of the field {@code name} of a connector, so the cut never leaves half of a character.
 */
class ConnectorNamesTest {

	/** A character outside the Basic Multilingual Plane: 2 Java chars, 1 code point. */
	private static final String GRINNING_FACE = new String(Character.toChars(0x1F600));

	@Test
	void numberedGivesTheNameWithAnUnderscoreAndTheNumberWhenTheNameIsShort() {
		assertThat(ConnectorNames.numbered("GitHub", 2)).isEqualTo("GitHub_2");
		assertThat(ConnectorNames.numbered("GitHub", 3)).isEqualTo("GitHub_3");
	}

	@Test
	void numberedKeepsTheWholeNameWhenTheNameWithTheNumberHasExactly100Characters() {
		String name = "d".repeat(98);

		assertThat(ConnectorNames.numbered(name, 2)).isEqualTo(name + "_2").hasSize(FieldRules.NAME_MAX_LENGTH);
	}

	@Test
	void numberedCutsTheNameBy1CharacterWhenTheNameWithTheNumberHas101Characters() {
		assertThat(ConnectorNames.numbered("d".repeat(99), 2)).isEqualTo("d".repeat(98) + "_2");
	}

	@Test
	void numberedKeepsEachDigitOfTheNumberWhenTheNameHas100Characters() {
		String name = "d".repeat(FieldRules.NAME_MAX_LENGTH);

		assertThat(ConnectorNames.numbered(name, 2)).isEqualTo("d".repeat(98) + "_2");
		assertThat(ConnectorNames.numbered(name, 100)).isEqualTo("d".repeat(96) + "_100");
	}

	/**
	 * The name has 100 code points and 101 chars: the 98th code point is a character of 2 chars. A cut after 98 chars
	 * would keep only the first half of it.
	 */
	@Test
	void numberedCountsACharacterOutsideTheBasicPlaneAsOneCharacterAndKeepsItWholeWhenItCutsTheName() {
		String name = "d".repeat(97) + GRINNING_FACE + "dd";
		assertThat(name.codePointCount(0, name.length())).as("the characters of the name")
			.isEqualTo(FieldRules.NAME_MAX_LENGTH);

		assertThat(ConnectorNames.numbered(name, 2)).isEqualTo("d".repeat(97) + GRINNING_FACE + "_2");
	}

}
