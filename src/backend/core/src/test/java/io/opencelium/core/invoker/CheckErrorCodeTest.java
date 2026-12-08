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

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			unknown-element   | The invoker format has no such element at this place.
			unknown-attribute | The invoker format has no such attribute for this element.
			missing-element   | A mandatory element is missing.
			missing-attribute | A mandatory attribute is missing.
			repeated-element  | The element occurs more times than the invoker format permits.
			unexpected-text   | The element has a text, but the invoker format permits no text in it.
			invalid-value     | The value is outside its type, its format, its fixed list or the limits of its text.
			duplicate-value   | Another element on the same level has the same name, ID or status.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfTheStructure(String code, String message) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.isEqualTo(message);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			invalid-id                | An ID has 1 to 100 characters. It starts with a letter A to Z or a to z and has only these letters, digits, _ and -.
			invalid-item-name         | An item name is not empty, has no brace and no white space, and does not start with #.
			item-value-not-allowed    | Only a public item has a default value.
			item-required-not-allowed | A private item has no required flag.
			invalid-placeholder       | A placeholder has no closing brace, or its item name is not correct.
			unknown-item              | The placeholder names no item of the config.
			query-in-url              | The URL has a query string. Give each query parameter as a parameter of the request.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfAnIdItemPlaceholderOrUrl(String code,
			String message) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.isEqualTo(message);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			path-parameter-not-required     | A path parameter is always required.
			invalid-path-parameter-name     | The name of a path parameter has 1 to 100 characters. It starts with a letter A to Z or a to z and has only these letters, digits and _.
			path-parameter-not-in-url       | The path of the URL has no :name for this path parameter.
			unknown-path-parameter          | A :name in the path of the URL names no path parameter of the request.
			missing-items                   | An array has items, the shape of each element.
			array-option-not-allowed        | Only an array parameter has the attributes style and explode.
			invalid-style                   | The style does not fit the place: matrix, label or simple for a path parameter; form, spaceDelimited or pipeDelimited for a query parameter.
			content-type-header-not-allowed | A request has no header Content-Type. The contentType of the body gives it.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfAParameterOrHeader(String code, String message) {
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
