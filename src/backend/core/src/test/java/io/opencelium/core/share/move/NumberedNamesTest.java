package io.opencelium.core.share.move;

import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A name that the owner uses already gets {@code _} and a number: {@code GitHub_2}, then {@code GitHub_3}. The name
 * with the number is not longer than the longest name of the feature, so core cuts the end of a long name and keeps
 * the number whole. A character is a Unicode code point, so the cut never leaves half of a character. The lookup of a
 * used name compares the name keys that the feature gives.
 */
class NumberedNamesTest {

	private static final int MAX_LENGTH = 100;

	/** A character outside the Basic Multilingual Plane: 2 Java chars, 1 code point. */
	private static final String GRINNING_FACE = new String(Character.toChars(0x1F600));

	private final NumberedNames names = new NumberedNames(MAX_LENGTH, name -> name.toLowerCase(Locale.ROOT));

	@Test
	void numberedGivesTheNameWithAnUnderscoreAndTheNumberWhenTheNameIsShort() {
		assertThat(names.numbered("GitHub", 2)).isEqualTo("GitHub_2");
		assertThat(names.numbered("GitHub", 3)).isEqualTo("GitHub_3");
	}

	@Test
	void numberedAddsTheNumberAgainWhenTheNameEndsWithANumberAlready() {
		assertThat(names.numbered("GitHub_2", 2)).isEqualTo("GitHub_2_2");
	}

	@Test
	void numberedKeepsTheWholeNameWhenTheNameWithTheNumberHasExactlyTheLongestLength() {
		String name = "d".repeat(98);

		assertThat(names.numbered(name, 2)).isEqualTo(name + "_2").hasSize(100);
	}

	@Test
	void numberedCutsTheNameBy1CharacterWhenTheNameWithTheNumberIs1CharacterTooLong() {
		assertThat(names.numbered("d".repeat(99), 2)).isEqualTo("d".repeat(98) + "_2");
	}

	@Test
	void numberedKeepsEachDigitOfTheNumberWhenTheNameHasTheLongestLength() {
		String name = "d".repeat(100);

		assertThat(names.numbered(name, 2)).isEqualTo("d".repeat(98) + "_2");
		assertThat(names.numbered(name, 100)).isEqualTo("d".repeat(96) + "_100");
	}

	/**
	 * The name has 100 code points and 101 chars: the 98th code point is a character of 2 chars. A cut after 98 chars
	 * would keep only the first half of it.
	 */
	@Test
	void numberedCountsACharacterOutsideTheBasicPlaneAsOneCharacterAndKeepsItWholeWhenItCutsTheName() {
		String name = "d".repeat(97) + GRINNING_FACE + "dd";
		assertThat(name.codePointCount(0, name.length())).as("the characters of the name").isEqualTo(100);

		String numbered = names.numbered(name, 2);

		assertThat(numbered).isEqualTo("d".repeat(97) + GRINNING_FACE + "_2");
		assertThat(numbered.codePointCount(0, numbered.length())).as("the characters of the name with the number")
			.isEqualTo(100);
	}

	@Test
	void numberedCutsTheNameToTheLongestNameOfTheFeatureWhenTheFeatureHasAShorterLimit() {
		NumberedNames shortNames = new NumberedNames(8, name -> name);

		assertThat(shortNames.numbered("Helpdesk", 2)).isEqualTo("Helpde_2");
	}

	@Test
	void lowestFreeGivesTheNumber2WhenNoResourceHasTheNumberedName() {
		assertThat(names.lowestFree("GitHub", Set.of("github")::contains)).isEqualTo("GitHub_2");
	}

	@Test
	void lowestFreeGivesTheFirstNumberOfAGapWhenResourcesHaveTheNumbersAroundIt() {
		assertThat(names.lowestFree("GitHub", Set.of("github", "github_2", "github_3", "github_5")::contains))
			.isEqualTo("GitHub_4");
	}

}
