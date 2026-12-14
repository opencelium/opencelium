package io.opencelium.core.invoker.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The warning codes of an invoker file. An HTTP client compares a code of the 1 list of the warnings, so a code never
 * goes away and never changes its text. Each code has 1 fixed message, which holds no value of a file.
 */
class WarningCodeTest {

	/**
	 * The fixed message of each of these codes is not part of the rules, so the test asks only for a message. The
	 * warning {@code name-in-use} of the upload is in the same list as the conversion warnings, so that an upload result
	 * item gives its warnings in 1 list.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "name-in-use", "icon-removed", "test-operation-changed", "test-operation-removed",
			"extra-test-operation", "path-parameter-renamed", "content-type-header-removed", "field-type-removed",
			"error-condition-not-found", "pagination-part-removed", "pagination-removed", "duplicate-field-removed",
			"field-part-removed", "body-fields-removed" })
	void valuesHaveTheCodeWithAMessageWhenTheCodeIsAWarningOfAnInvokerFile(String code) {
		assertThat(WarningCode.values()).filteredOn(warning -> warning.code().equals(code))
			.as("the warning codes with the code %s", code)
			.singleElement()
			.extracting(WarningCode::message)
			.asString()
			.isNotBlank();
	}

	@Test
	void codeIsDifferentForEachWarningCode() {
		assertThat(WarningCode.values()).as("the warning codes").isNotEmpty()
			.extracting(WarningCode::code)
			.doesNotHaveDuplicates();
	}

	@Test
	void messageIsNotBlankForEachWarningCode() {
		assertThat(WarningCode.values()).as("the warning codes").isNotEmpty()
			.extracting(WarningCode::message)
			.allSatisfy(message -> assertThat(message).isNotBlank());
	}

}
