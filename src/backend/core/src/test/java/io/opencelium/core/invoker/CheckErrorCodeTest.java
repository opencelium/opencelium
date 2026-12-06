package io.opencelium.core.invoker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The error codes of the check result. An HTTP client compares a code for the life of the invoker format, so a code
 * never goes away and never changes its text. Each code has 1 fixed message, which holds no value of a file.
 */
class CheckErrorCodeTest {

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			doctype-not-allowed | The file has a document type definition (DOCTYPE). An invoker file must not have one.
			syntax-error        | The file is not well-formed XML.
			too-deep            | The XML is deeper than 64 levels.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfTheXmlReader(String code, String message) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.isEqualTo(message);
	}

	@Test
	void codeHasOnlyLowerCaseLettersAndHyphensForEachErrorCode() {
		assertThat(CheckErrorCode.values()).extracting(CheckErrorCode::code)
			.allSatisfy(code -> assertThat(code).matches("[a-z]+(-[a-z]+)*"));
	}

	@Test
	void codeIsDifferentForEachErrorCode() {
		assertThat(CheckErrorCode.values()).extracting(CheckErrorCode::code).doesNotHaveDuplicates();
	}

	@Test
	void messageIsNotBlankForEachErrorCode() {
		assertThat(CheckErrorCode.values()).extracting(CheckErrorCode::message)
			.allSatisfy(message -> assertThat(message).isNotBlank());
	}

}
