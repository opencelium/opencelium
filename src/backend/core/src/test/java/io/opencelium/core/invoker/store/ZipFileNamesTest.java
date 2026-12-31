package io.opencelium.core.invoker.store;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In 1 ZIP file, a later file with the file name of an earlier file, not case-sensitive, gets {@code -} and the lowest
 * available number before the extension: {@code a_b.xml}, {@code a_b-2.xml}. A number that an earlier file name has
 * already is not available.
 */
class ZipFileNamesTest {

	@Test
	void fileNamesGivesEachFileNameWithoutANumberWhenTheFileNamesDiffer() {
		assertThat(ZipFileNames.fileNames(List.of("Example Desk", "a/b", ".desk")))
			.containsExactly("Example Desk.xml", "a_b.xml", "_desk.xml");
	}

	@Test
	void fileNamesGivesTheLaterFileTheNumber2WhenTwoInvokerNamesGiveTheSameFileName() {
		assertThat(ZipFileNames.fileNames(List.of("a/b", "a:b"))).containsExactly("a_b.xml", "a_b-2.xml");
	}

	@Test
	void fileNamesGivesTheLaterFileTheNumber2WhenTwoFileNamesDifferOnlyInTheCaseOfTheirLetters() {
		assertThat(ZipFileNames.fileNames(List.of("ABC", "abc"))).containsExactly("ABC.xml", "abc-2.xml");
	}

	@Test
	void fileNamesGivesTheNumbers2And3WhenThreeInvokerNamesAreEqual() {
		assertThat(ZipFileNames.fileNames(List.of("Desk", "Desk", "Desk"))).containsExactly("Desk.xml",
				"Desk-2.xml", "Desk-3.xml");
	}

	@Test
	void fileNamesSkipsTheNumberOfAnEarlierFileNameWhenItGivesALaterFileTheLowestAvailableNumber() {
		assertThat(ZipFileNames.fileNames(List.of("a_b-2", "a_b", "a_b"))).containsExactly("a_b-2.xml",
				"a_b.xml", "a_b-3.xml");
	}

	@Test
	void fileNamesSkipsTheNumberOfAnEarlierFileNameWhenTheEarlierFileNameDiffersOnlyInTheCaseOfItsLetters() {
		assertThat(ZipFileNames.fileNames(List.of("Desk", "DESK-2", "desk"))).containsExactly("Desk.xml",
				"DESK-2.xml", "desk-3.xml");
	}

	/**
	 * The third invoker name gives the file name {@code Desk-2.xml}, which the second file got with its number, so the
	 * third file gets a number too and no 2 entries of the ZIP file have 1 file name.
	 */
	@Test
	void fileNamesGivesANumberToAFileNameWhenAnEarlierFileGotThatFileNameWithItsNumber() {
		assertThat(ZipFileNames.fileNames(List.of("Desk", "Desk", "Desk-2"))).containsExactly("Desk.xml",
				"Desk-2.xml", "Desk-2-2.xml");
	}

	/** In the Turkish locale, the lower case of {@code I} is the dotless {@code ı}. */
	@Test
	void fileNamesGivesTheLaterFileANumberWhenTheDefaultLocaleIsTurkishAndTheFileNamesDifferOnlyInCase() {
		Locale before = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));

			assertThat(ZipFileNames.fileNames(List.of("INVOKER TITLE", "invoker title")))
				.containsExactly("INVOKER TITLE.xml", "invoker title-2.xml");
		}
		finally {
			Locale.setDefault(before);
		}
	}

}
