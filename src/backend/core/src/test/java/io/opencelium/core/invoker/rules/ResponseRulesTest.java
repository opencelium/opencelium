package io.opencelium.core.invoker.rules;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.example;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The check names each incorrect response with its line number, its element path and its error code. A status is an
 * HTTP status code from 100 to 599, a range from {@code 1XX} to {@code 5XX} or {@code default}. Only a response for a
 * success status ({@code 200} to {@code 299} or {@code 2XX}) or {@code default} has error conditions; each error
 * condition of another response is an error. A response with an incorrect status gets no
 * error for its error conditions as such, because it is not known whether they are permitted; the other errors of its
 * error conditions stay.
 * <p>
 * Each test changes parts of the example file, so that the file has exactly the errors of those parts. A test of a
 * correct status also gives the file 1 known error, so that the test shows that the check runs the rules and that the
 * correct status adds no error.
 */
class ResponseRulesTest {

	private static final String RESPONSE_1 = "/invoker/operations/operation[1]/responses/response[1]";

	private static final String RESPONSE_2 = "/invoker/operations/operation[2]/responses/response[1]";

	/** The start tag of the response of the first operation, on the line 18; its 2 error conditions follow. */
	private static final String STATUS_1 = "<response status=\"200\">";

	/** The response of the second operation, on the line 36; it has no error condition. */
	private static final String RESPONSE_2_TAG = "        <response status=\"201\"/>";

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "600", "99", "0", "1000", "0200", "-200", "2xx", "6XX", "0XX", "2XXX", "XX", "20X", "2X0",
			"Default", "DEFAULT", "success", " 200", "200 ", "", "\u0662\u0660\u0660" })
	void checkGivesInvalidStatusAtTheStatusWhenTheStatusIsNoCodeNoRangeAndNotDefault(String status) {
		String file = example(RESPONSE_2_TAG, "        <response status=\"" + status + "\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(36, RESPONSE_2 + "/@status", "invalid-status"));
	}

	@Test
	void checkGivesOnlyInvalidStatusWhenAResponseWithAnIncorrectStatusHasErrorConditions() {
		String file = example(STATUS_1, "<response status=\"600\">");

		assertThat(errorsOf(file)).containsExactly(new Found(18, RESPONSE_1 + "/@status", "invalid-status"));
	}

	/** A response for an error status, for example 404, with 1 correct error condition gets 1 error. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "404", "100", "199", "300", "500", "599", "1XX", "3XX", "4XX", "5XX" })
	void checkGivesErrorConditionNotAllowedAtTheErrorConditionWhenTheStatusIsNoSuccessAndNotDefault(String status) {
		String file = example(RESPONSE_2_TAG,
				"        <response status=\"" + status + "\"><errorIf contains=\"Not found\"/></response>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(36, RESPONSE_2 + "/errorIf[1]", "error-condition-not-allowed"));
	}

	@Test
	void checkGivesErrorConditionNotAllowedAtEachErrorConditionWhenAnErrorStatusHasTwo() {
		String file = example(STATUS_1, "<response status=\"404\">");

		assertThat(errorsOf(file)).containsExactly(
				new Found(23, RESPONSE_1 + "/errorIf[1]", "error-condition-not-allowed"),
				new Found(24, RESPONSE_1 + "/errorIf[2]", "error-condition-not-allowed"));
	}

	/** The 2 errors are on 1 element; the check result gives no order for the errors of 1 element. */
	@Test
	void checkGivesErrorConditionNotAllowedAndInvalidPathWhenAnErrorStatusHasAConditionWithAnIncorrectPath() {
		String file = example(RESPONSE_2_TAG,
				"        <response status=\"404\"><errorIf path=\"body.a\" exists=\"true\"/></response>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(
				new Found(36, RESPONSE_2 + "/errorIf[1]", "error-condition-not-allowed"),
				new Found(36, RESPONSE_2 + "/errorIf[1]/@path", "invalid-path"));
	}

	@Test
	void checkGivesInvalidStatusAndTheErrorOfTheConditionWhenAnIncorrectStatusHasAConditionWithAnIncorrectPath() {
		String file = example(RESPONSE_2_TAG,
				"        <response status=\"600\"><errorIf path=\"body.a\" exists=\"true\"/></response>");

		assertThat(errorsOf(file)).containsExactly(new Found(36, RESPONSE_2 + "/@status", "invalid-status"),
				new Found(36, RESPONSE_2 + "/errorIf[1]/@path", "invalid-path"));
	}

	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenTwoResponsesAreIncorrect() {
		String file = changed(example(STATUS_1, "<response status=\"2xx\">"), RESPONSE_2_TAG,
				"        <response status=\"404\"><errorIf contains=\"Not found\"/></response>");

		assertThat(errorsOf(file)).containsExactly(new Found(18, RESPONSE_1 + "/@status", "invalid-status"),
				new Found(36, RESPONSE_2 + "/errorIf[1]", "error-condition-not-allowed"));
	}

	/**
	 * The response of the first operation keeps its 2 error conditions with the correct status, and a second response
	 * of the second operation has the incorrect status {@code 6XX}.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "201", "204", "299", "2XX", "default" })
	void checkGivesNoErrorOfTheResponseWhenASuccessStatusOrDefaultHasErrorConditions(String status) {
		String file = changed(example(STATUS_1, "<response status=\"" + status + "\">"), RESPONSE_2_TAG,
				RESPONSE_2_TAG + "<response status=\"6XX\"/>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(36, "/invoker/operations/operation[2]/responses/response[2]/@status",
					"invalid-status"));
	}

	/** The response of the second operation has the correct status, and a second response has the status 6XX. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "100", "101", "199", "204", "301", "404", "500", "599", "1XX", "2XX", "3XX", "4XX", "5XX",
			"default" })
	void checkGivesNoErrorOfTheResponseWhenTheStatusIsACodeARangeOrDefaultWithoutErrorConditions(String status) {
		String file = example(RESPONSE_2_TAG,
				"        <response status=\"" + status + "\"/><response status=\"6XX\"/>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(36, "/invoker/operations/operation[2]/responses/response[2]/@status",
					"invalid-status"));
	}

	/**
	 * The file with each part has the statuses 200, 4XX with a body, default and 201, and error conditions with each
	 * operator, so only the changed status has an error. Its response 4XX is on the line 79.
	 */
	@Test
	void checkGivesOnlyTheErrorOfTheChangedStatusWhenTheFileWithEachPartHasAnIncorrectStatus() {
		String file = changed(InvokerFiles.eachPart(""), "<response status=\"4XX\">", "<response status=\"4xx\">");

		assertThat(errorsOf(file)).containsExactly(
				new Found(79, "/invoker/operations/operation[1]/responses/response[2]/@status", "invalid-status"));
	}

}
