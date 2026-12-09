package io.opencelium.core.invoker.store;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The file name of a download is the invoker name with the extension {@code .xml}. Each character of
 * <code>\ / : * ? " &lt; &gt; |</code> and a {@code .} at the start of the invoker name become {@code _}; each other
 * character stays, also a {@code .} after the start and a character outside ASCII. In 1 ZIP file, a later file with the
 * file name of an earlier file, not case-sensitive, gets {@code -} and the lowest available number before the
 * extension: {@code a_b.xml}, {@code a_b-2.xml}. A number that an earlier file name has already is not available. The
 * compare of 2 file names is the same in each locale.
 */
class DownloadFileNamesTest {

	/** A character outside the Basic Multilingual Plane: 2 Java chars, 1 code point. */
	private static final String GRINNING_FACE = new String(Character.toChars(0x1F600));

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\\", "/", ":", "*", "?", "\"", "<", ">", "|" })
	void fileNameGivesAnUnderscoreForTheCharacterWhenTheInvokerNameHasACharacterThatAFileNameCannotHave(
			String character) {
		assertThat(DownloadFileNames.fileName("Desk" + character + "Tickets")).isEqualTo("Desk_Tickets.xml");
	}

	@Test
	void fileNameGivesAnUnderscoreForEachCharacterWhenTheInvokerNameHasEachCharacterThatAFileNameCannotHave() {
		assertThat(DownloadFileNames.fileName("a\\b/c:d*e?f\"g<h>i|j")).isEqualTo("a_b_c_d_e_f_g_h_i_j.xml");
	}

	@Test
	void fileNameGivesAnUnderscoreForTheDotWhenTheInvokerNameStartsWithADot() {
		assertThat(DownloadFileNames.fileName(".desk")).isEqualTo("_desk.xml");
	}

	@Test
	void fileNameKeepsTheDotWhenTheDotIsNotAtTheStartOfTheInvokerName() {
		assertThat(DownloadFileNames.fileName("Desk v1.2")).isEqualTo("Desk v1.2.xml");
	}

	@Test
	void fileNameGivesAnUnderscoreOnlyForTheFirstDotWhenTheInvokerNameStartsWithTwoDots() {
		assertThat(DownloadFileNames.fileName("..x")).isEqualTo("_.x.xml");
	}

	@Test
	void fileNameGivesTheInvokerNameWithTheExtensionWhenTheInvokerNameHasNoCharacterThatAFileNameCannotHave() {
		assertThat(DownloadFileNames.fileName("Example Desk")).isEqualTo("Example Desk.xml");
		assertThat(DownloadFileNames.fileName("Äpfel Desk " + GRINNING_FACE))
			.isEqualTo("Äpfel Desk " + GRINNING_FACE + ".xml");
	}

	@Test
	void fileNamesGivesEachFileNameWithoutANumberWhenTheFileNamesDiffer() {
		assertThat(DownloadFileNames.fileNames(List.of("Example Desk", "a/b", ".desk")))
			.containsExactly("Example Desk.xml", "a_b.xml", "_desk.xml");
	}

	@Test
	void fileNamesGivesTheLaterFileTheNumber2WhenTwoInvokerNamesGiveTheSameFileName() {
		assertThat(DownloadFileNames.fileNames(List.of("a/b", "a:b"))).containsExactly("a_b.xml", "a_b-2.xml");
	}

	@Test
	void fileNamesGivesTheLaterFileTheNumber2WhenTwoFileNamesDifferOnlyInTheCaseOfTheirLetters() {
		assertThat(DownloadFileNames.fileNames(List.of("ABC", "abc"))).containsExactly("ABC.xml", "abc-2.xml");
	}

	@Test
	void fileNamesGivesTheNumbers2And3WhenThreeInvokerNamesAreEqual() {
		assertThat(DownloadFileNames.fileNames(List.of("Desk", "Desk", "Desk"))).containsExactly("Desk.xml",
				"Desk-2.xml", "Desk-3.xml");
	}

	@Test
	void fileNamesSkipsTheNumberOfAnEarlierFileNameWhenItGivesALaterFileTheLowestAvailableNumber() {
		assertThat(DownloadFileNames.fileNames(List.of("a_b-2", "a_b", "a_b"))).containsExactly("a_b-2.xml",
				"a_b.xml", "a_b-3.xml");
	}

	@Test
	void fileNamesSkipsTheNumberOfAnEarlierFileNameWhenTheEarlierFileNameDiffersOnlyInTheCaseOfItsLetters() {
		assertThat(DownloadFileNames.fileNames(List.of("Desk", "DESK-2", "desk"))).containsExactly("Desk.xml",
				"DESK-2.xml", "desk-3.xml");
	}

	/**
	 * The third invoker name gives the file name {@code Desk-2.xml}, which the second file got with its number, so the
	 * third file gets a number too and no 2 entries of the ZIP file have 1 file name.
	 */
	@Test
	void fileNamesGivesANumberToAFileNameWhenAnEarlierFileGotThatFileNameWithItsNumber() {
		assertThat(DownloadFileNames.fileNames(List.of("Desk", "Desk", "Desk-2"))).containsExactly("Desk.xml",
				"Desk-2.xml", "Desk-2-2.xml");
	}

	/** In the Turkish locale, the lower case of {@code I} is the dotless {@code ı}. */
	@Test
	void fileNamesGivesTheLaterFileANumberWhenTheDefaultLocaleIsTurkishAndTheFileNamesDifferOnlyInCase() {
		Locale before = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));

			assertThat(DownloadFileNames.fileNames(List.of("INVOKER TITLE", "invoker title")))
				.containsExactly("INVOKER TITLE.xml", "invoker title-2.xml");
		}
		finally {
			Locale.setDefault(before);
		}
	}

}
