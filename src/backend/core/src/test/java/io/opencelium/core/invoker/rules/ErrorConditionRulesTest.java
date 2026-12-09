package io.opencelium.core.invoker.rules;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.example;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The check names each incorrect error condition and path with its line number, its element path and its error code.
 * An error condition has exactly 1 of {@code exists}, {@code equals} and {@code contains}; {@code exists} and
 * {@code equals} have a path, and {@code contains} has a path or none. A path is {@code body.$} or {@code header.$}
 * and a JSONPath of the Jayway dialect after the {@code $}, without the text {@code =~}, also in a quoted value, with
 * 500 characters or less.
 * <p>
 * Each test changes the error conditions of the first response of the example file, on the lines 23 and 24, so that
 * the file has exactly the errors of those parts. A test of a correct condition or path changes the other condition
 * into a known error, so that the test shows that the check runs the rules and that the correct part adds no error.
 */
class ErrorConditionRulesTest {

	private static final String RESPONSE_1 = "/invoker/operations/operation[1]/responses/response[1]";

	private static final String CONDITION_1 = RESPONSE_1 + "/errorIf[1]";

	private static final String CONDITION_2 = RESPONSE_1 + "/errorIf[2]";

	/** The first error condition of the example file, on the line 23. */
	private static final String ERROR_IF_1 = "<errorIf path=\"body.$.error\" exists=\"true\"/>";

	/** The second error condition of the example file, on the line 24. */
	private static final String ERROR_IF_2 = "<errorIf contains=\"Invalid session\"/>";

	/** The response of the second operation, on the line 36; it has no error condition. */
	private static final String RESPONSE_2_TAG = "        <response status=\"201\"/>";

	/** The example file with the path {@code body.$[?(@.a =~ /x/)]} in its first error condition gets 1 error. */
	@Test
	void checkGivesOneInvalidPathWhenTheExampleFileGetsThePathWithTheFilterRegex() {
		String file = example("body.$.error", "body.$[?(@.a =~ /x/)]");

		assertThat(errorsOf(file)).containsExactly(new Found(23, CONDITION_1 + "/@path", "invalid-path"));
	}

	/**
	 * The path {@code body.$..[} has an unclosed bracket. The paths with {@code =~} are refused also when the text is in
	 * a quoted value.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$..[", "body.$[", "body.$.", "body.$..", "body.$a", "body.a", "body", "$.a", "",
			" body.$.a", "body.$.a ", "Body.$.a", "HEADER.$.a", "response.$.a", "body.$.a b", "body.$[?]",
			"body.$[?(@.a ==)]", "body.$[?(@.a=~/x/)]", "body.$[?(@.a =~ /x/i)]", "header.$[?(@.a =~ /x/)]",
			"body.$[?(@.a[?(@.b =~ /x/)])]", "body.$[?(@.a == 'x =~ y')]", "body.$[?(@.a in ['=~'])]",
			"body.$[?(@.a == 'it\\'s' && @.b =~ /x/)]", "body.$[?(@.a == \"it's\" && @.b =~ /x/)]",
			"body.$[?(/x/ =~ @.a)]", "body.$['=~']" })
	void checkGivesInvalidPathAtThePathWhenThePathIsOutsideTheDialect(String path) {
		String file = example(ERROR_IF_1, "<errorIf path=\"" + xmlText(path) + "\" exists=\"true\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(23, CONDITION_1 + "/@path", "invalid-path"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<errorIf path=\"body.$..[\" contains=\"Invalid session\"/>",
			"<errorIf path=\"$.message\" contains=\"Invalid session\"/>",
			"<errorIf path=\"header.a\" equals=\"Invalid session\"/>", "<errorIf path=\"\" contains=\"x\"/>" })
	void checkGivesInvalidPathAtThePathWhenAConditionWithContainsOrEqualsHasAPathOutsideTheDialect(String condition) {
		String file = example(ERROR_IF_2, condition);

		assertThat(errorsOf(file)).containsExactly(new Found(24, CONDITION_2 + "/@path", "invalid-path"));
	}

	/** The second error condition gets the incorrect path {@code body.a}. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$", "header.$", "header.$.cookies", "header.$.cookies.SESSION",
			"header.$['Content-Type']", "body.$..id", "body.$[0].a", "body.$[*].id", "body.$.a[0:2]", "body.$['a b']",
			"body.$.items.length()", "body.$[?(@.a == 'x')]", "body.$[?(@.a[?(@.b == 1)])]",
			"body.$[?(@.a == 'x' && @.b == \"it's\")]" })
	void checkGivesNoErrorOfThePathWhenThePathIsInTheDialect(String path) {
		String file = changed(
				example(ERROR_IF_1, "<errorIf path=\"" + xmlText(path) + "\" exists=\"true\"/>"), ERROR_IF_2,
				"<errorIf path=\"body.a\" contains=\"Invalid session\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(24, CONDITION_2 + "/@path", "invalid-path"));
	}

	/** @return the text with the XML escapes of an attribute value in quotation marks */
	private static String xmlText(String text) {
		return text.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;");
	}

	/** The second error condition gets the incorrect path {@code body.a}; the length counts the prefix too. */
	@Test
	void checkGivesNoErrorOfThePathWhenThePathHas500Characters() {
		String path = pathOfLength(500);
		String file = changed(example(ERROR_IF_1, "<errorIf path=\"" + path + "\" exists=\"true\"/>"), ERROR_IF_2,
				"<errorIf path=\"body.a\" contains=\"Invalid session\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(24, CONDITION_2 + "/@path", "invalid-path"));
	}

	@Test
	void checkGivesInvalidPathAtThePathWhenThePathHas501Characters() {
		String path = pathOfLength(501);
		String file = example(ERROR_IF_1, "<errorIf path=\"" + path + "\" exists=\"true\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(23, CONDITION_1 + "/@path", "invalid-path"));
	}

	/** @return a path {@code body.$['aaa...']} in the dialect except for its length, with the number of characters */
	private static String pathOfLength(int length) {
		String path = "body.$['" + "a".repeat(length - "body.$['']".length()) + "']";
		assertThat(path).hasSize(length);
		return path;
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<errorIf/>", "<errorIf path=\"body.$.error\"/>", "<errorIf exists=\"true\"/>",
			"<errorIf exists=\"true\" equals=\"failed\"/>",
			"<errorIf exists=\"false\"/>", "<errorIf equals=\"failed\"/>",
			"<errorIf path=\"body.$.error\" exists=\"true\" equals=\"failed\"/>",
			"<errorIf path=\"body.$.error\" exists=\"true\" contains=\"failed\"/>",
			"<errorIf path=\"body.$.error\" equals=\"failed\" contains=\"failed\"/>",
			"<errorIf path=\"body.$.error\" exists=\"false\" equals=\"failed\" contains=\"failed\"/>" })
	void checkGivesInvalidErrorConditionAtTheConditionWhenItHasNotExactlyOneOperatorOrNoPathForExistsOrEquals(
			String condition) {
		String file = example(ERROR_IF_2, condition);

		assertThat(errorsOf(file)).containsExactly(new Found(24, CONDITION_2, "invalid-error-condition"));
	}

	/** The first error condition gets {@code exists} without a path. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<errorIf path=\"body.$.error\" exists=\"false\"/>",
			"<errorIf path=\"body.$.status\" equals=\"failed\"/>",
			"<errorIf path=\"header.$.cookies.SESSION\" exists=\"true\"/>",
			"<errorIf path=\"body.$.message\" contains=\"expired\"/>", "<errorIf contains=\"Invalid session\"/>" })
	void checkGivesNoErrorOfTheConditionWhenItHasOneOperatorAndThePathThatTheOperatorNeeds(String condition) {
		String file = changed(example(ERROR_IF_1, "<errorIf exists=\"true\"/>"), ERROR_IF_2, condition);

		assertThat(errorsOf(file)).containsExactly(new Found(23, CONDITION_1, "invalid-error-condition"));
	}

	/** The 2 errors are on 1 element; the check result gives no order for the errors of 1 element. */
	@Test
	void checkGivesInvalidErrorConditionAndInvalidPathWhenOneConditionHasTwoOperatorsAndAPathOutsideTheDialect() {
		String file = example(ERROR_IF_2, "<errorIf path=\"body.a\" exists=\"true\" equals=\"failed\"/>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(24, CONDITION_2, "invalid-error-condition"),
				new Found(24, CONDITION_2 + "/@path", "invalid-path"));
	}

	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenTwoConditionsOfAResponseAreIncorrect() {
		String file = changed(example(ERROR_IF_1, "<errorIf path=\"body.$..[\" exists=\"true\"/>"), ERROR_IF_2,
				"<errorIf exists=\"true\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(23, CONDITION_1 + "/@path", "invalid-path"),
				new Found(24, CONDITION_2, "invalid-error-condition"));
	}

	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenConditionsOfTwoResponsesAreIncorrect() {
		String file = changed(example("body.$.error", "body.$[?(@.a =~ /x/)]"), RESPONSE_2_TAG,
				"        <response status=\"201\"><errorIf equals=\"failed\"/></response>");

		assertThat(errorsOf(file)).containsExactly(new Found(23, CONDITION_1 + "/@path", "invalid-path"),
				new Found(36, "/invoker/operations/operation[2]/responses/response[1]/errorIf[1]",
						"invalid-error-condition"));
	}

}
