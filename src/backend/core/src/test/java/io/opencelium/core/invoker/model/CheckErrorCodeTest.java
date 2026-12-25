package io.opencelium.core.invoker.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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
			invoker-too-large | The invoker file is larger than the limit of the setting invokers.max-size-mb.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsTheErrorOfTheSizeLimitOfAFile(String code, String message) {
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
			invalid-header-name             | 'The name of a request header has only letters A to Z or a to z, digits and the characters !#$%&''*+-.^_`|~.'
			invalid-header-value            | The value of a request header has a line break, another control character or a character outside ISO-8859-1.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfAParameterOrHeader(String code, String message) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.isEqualTo(message);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			invalid-media-type          | The contentType is not a media type such as application/json.
			body-fields-not-allowed     | A body with a text or binary media type has no type, no fields and no items.
			graphql-not-allowed         | Only a JSON body has the attribute graphql.
			missing-graphql-query       | A GraphQL body has the field query, a text.
			invalid-xml-root            | An XML body is an object with exactly 1 field, the root element.
			invalid-xml-name            | In an XML body, a field name is an XML name with an optional prefix, @ and such a name, or #text.
			xml-value-not-simple        | An attribute and #text have a value of the type string, integer, number or boolean.
			fields-not-allowed          | Only an object or an array has child fields.
			items-not-allowed           | Only an array has items.
			indexed-field-not-allowed   | Only an array has indexed fields.
			missing-index               | A field of an array is an indexed field: it has an index.
			invalid-index               | The indexes of the indexed fields of an array start at 0 and have no gap and no repeat.
			missing-name                | A field has a name. Only an indexed field of an array outside an XML body has none.
			name-with-index-not-allowed | Outside an XML body, an indexed field has no name: the index is in its place.
			binary-not-allowed          | Only a field of a multipart body has the format binary.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfABodyOrField(String code, String message) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.isEqualTo(message);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			invalid-status              | A status is an HTTP status code from 100 to 599, a range from 1XX to 5XX, or default.
			error-condition-not-allowed | Only a response for a success status (2XX) or default has error conditions.
			invalid-error-condition     | An error condition has exactly 1 of exists, equals and contains. exists and equals need a path.
			invalid-path                | A path has 500 characters or less. It is body.$ or header.$ and a JSONPath without the text =~. In a step item, repair the path first: until then, the check does not look for unused authentication steps.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfAResponseErrorConditionOrPath(String code,
			String message) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.isEqualTo(message);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			unknown-test-operation | The attribute test names no operation of the invoker.
			missing-test-default   | The test operation runs without input, so each of its required parameters, headers and fields has a default value.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfTheTestOperation(String code, String message) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.isEqualTo(message);
	}

	/**
	 * The text of a step item that is not 1 correct step reference hides the search for the unused authentication
	 * steps, so the message of its error says that the user repairs the text first.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			extra-step-item-text   | The text of a step item is 1 step reference and no other character. Repair this text first: until then, the check does not look for unused authentication steps.
			invalid-step-reference | A step reference is an opening brace, #, a step ID, a dot, a path and a closing brace. Repair this text first: until then, the check does not look for unused authentication steps.
			""")
	void valuesHaveTheCodeWithItsFixedMessageWhenTheCodeIsAnErrorOfTheTextOfAStepItem(String code, String message) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.isEqualTo(message);
	}

	/** The fixed message of each of these codes is not part of the rules, so the test asks only for a message. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "missing-item-text", "item-reference-not-allowed", "encode-not-allowed",
			"lifetime-not-allowed", "invalid-lifetime", "step-reference-not-allowed", "unknown-step" })
	void valuesHaveTheCodeWithAMessageWhenTheCodeIsAnErrorOfAnItemKindOrAStepReference(String code) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.asString()
			.isNotBlank();
	}

	/** The fixed message of each of these codes is not part of the rules, so the test asks only for a message. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "reference-cycle", "unused-step", "missing-step-default", "step-id-in-use" })
	void valuesHaveTheCodeWithAMessageWhenTheCodeIsAnErrorOfAReferenceCycleOrAnAuthenticationStep(String code) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.asString()
			.isNotBlank();
	}

	/** The fixed message of each of these codes is not part of the rules, so the test asks only for a message. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "pagination-attribute-not-allowed", "missing-target", "missing-next", "extra-target",
			"unknown-target", "target-not-query", "invalid-start-value" })
	void valuesHaveTheCodeWithAMessageWhenTheCodeIsAnErrorOfThePagingKindOrTheTargetOfAPagination(String code) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.asString()
			.isNotBlank();
	}

	/** The fixed message of each of these codes is not part of the rules, so the test asks only for a message. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "indefinite-path", "items-not-body-path" })
	void valuesHaveTheCodeWithAMessageWhenTheCodeIsAnErrorOfAPathOfAPagination(String code) {
		assertThat(CheckErrorCode.values()).filteredOn(error -> error.code().equals(code))
			.as("the error codes with the code %s", code)
			.singleElement()
			.extracting(CheckErrorCode::message)
			.asString()
			.isNotBlank();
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
