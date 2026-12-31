package io.opencelium.core.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class DownloadFileNamesTest {

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\\", "/", ":", "*", "?", "\"", "<", ">", "|" })
	void fileNameGivesAnUnderscoreWhenTheNameHasACharacterThatAFileNameCannotHave(String character) {
		assertThat(DownloadFileNames.fileName("Tickets" + character + "CMDB", ".json")).isEqualTo("Tickets_CMDB.json");
	}

	@Test
	void fileNameGivesAnUnderscoreForEachCharacterWhenTheNameHasEachCharacterThatAFileNameCannotHave() {
		assertThat(DownloadFileNames.fileName("a\\b/c:d*e?f\"g<h>i|j", ".json")).isEqualTo("a_b_c_d_e_f_g_h_i_j.json");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ ".tickets, _tickets.json", "..tickets, _.tickets.json", "Tickets v1.2, Tickets v1.2.json" })
	void fileNameGivesAnUnderscoreOnlyForADotAtTheStartWhenTheNameHasDots(String name, String fileName) {
		assertThat(DownloadFileNames.fileName(name, ".json")).isEqualTo(fileName);
	}

	@Test
	void fileNameKeepsTheNameWhenEachCharacterIsPermitted() {
		assertThat(DownloadFileNames.fileName("Tickets für Köln \uD83D\uDE00", ".json"))
			.isEqualTo("Tickets für Köln \uD83D\uDE00.json");
	}

	@Test
	void fileNameEndsWithTheExtensionOfTheFeatureWhenTheFileIsAnInvokerFile() {
		assertThat(DownloadFileNames.fileName("Example/Desk", ".xml")).isEqualTo("Example_Desk.xml");
	}

}
