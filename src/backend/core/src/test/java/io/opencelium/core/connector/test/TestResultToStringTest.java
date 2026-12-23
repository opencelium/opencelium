package io.opencelium.core.connector.test;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.connector.shared.TestReason;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestResultResponse;
import io.opencelium.core.connector.shared.TestStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The message of a connector test can name the path of an error condition, and a filter in the path can hold a
 * credential. A log line can show the text of a record, so the text of each record with the message has no message. It
 * has the reason, so that the text still tells what happened.
 */
class TestResultToStringTest {

	private static final String VALUE = "user-in-the-filter";

	@ParameterizedTest(name = "{0}")
	@MethodSource("recordsWithTheMessage")
	void toStringShowsTheReasonAndNoPartOfTheMessageWhenTheTestFailed(String form, String reason, Object model) {
		assertThat(model.toString()).contains(reason).doesNotContain(VALUE);
	}

	static Stream<Arguments> recordsWithTheMessage() {
		String message = "An error condition of the request check applies at body.$.errors[?(@.user == '" + VALUE
				+ "')].code. Examine the request.";
		TestResult result = new TestResult(TestStatus.DOWN, Instant.parse("2026-12-16T08:30:00Z"),
				TestReason.ERROR_CONDITION, 200, null, message);
		TestStep step = new TestStep(TestStep.Kind.TEST, "check", null, TestStep.Outcome.FAILED, 200, 12L,
				TestReason.ERROR_CONDITION, message);
		return Stream.of(arguments("the result", "ERROR_CONDITION", result),
				arguments("a request of the test", "ERROR_CONDITION", step),
				arguments("the result with its requests", "ERROR_CONDITION",
						new TestRunResult.Tested(result, List.of(step))),
				arguments("the JSON form of the result", "error-condition", TestResultResponse.of(result)),
				arguments("the JSON form of a request", "error-condition", TestStepResponse.of(step)),
				arguments("the response to the test", "error-condition",
						ConnectorTestResponse.of(result, List.of(step))));
	}

}
