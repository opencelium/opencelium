package io.opencelium.core.connector.test;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestResultResponse;

/**
 * The JSON form of the response to a test of a connector: the fields of the result that the read keeps, and the list of
 * the requests of the test. Each field is in the body, also a field without a value: it is {@code null} then. The time
 * is in ISO 8601 and in UTC.
 *
 * @param status     the status: {@code ok}, {@code auth-failed} or {@code down}
 * @param testedAt   the time of the test, for example {@code 2026-12-16T08:30:00Z}
 * @param reason     the reason, or {@code null}
 * @param statusCode the status code of the response of the external system, or {@code null}
 * @param step       the ID of the authentication step that failed, or {@code null}
 * @param message    the fixed message of the reason, or {@code null}
 * @param steps      each request of the test in its order
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorTestResponse", description = "The response to a test of a connector: the result of the test"
		+ " and the list of its requests. Each field is in the body, also a field with null. The response holds no value"
		+ " of an item, no header and no body of the external system.")
record ConnectorTestResponse(@Schema(description = TestResultResponse.STATUS_DESCRIPTION) String status,
		@Schema(description = TestResultResponse.TESTED_AT_DESCRIPTION) String testedAt,
		@Schema(description = TestResultResponse.REASON_DESCRIPTION) String reason,
		@Schema(description = TestResultResponse.STATUS_CODE_DESCRIPTION) Integer statusCode,
		@Schema(description = TestResultResponse.STEP_DESCRIPTION) String step,
		@Schema(description = TestResultResponse.MESSAGE_DESCRIPTION) String message,
		@Schema(description = "Each request of the test in its order: each authentication step that the test request"
				+ " needs, also a step that a kept value made unnecessary, and the test request. After a repeat because"
				+ " of the status code 401 of a kept value, the requests of the first attempt come first and the"
				+ " requests of the repeat follow. The read and the list do not show this field.")
		List<TestStepResponse> steps) {

	/**
	 * @param result the result of the test
	 * @param steps  each request of the test in its order
	 */
	static ConnectorTestResponse of(TestResult result, List<TestStep> steps) {
		TestResultResponse shared = TestResultResponse.of(result);
		return new ConnectorTestResponse(shared.status(), shared.testedAt(), shared.reason(), shared.statusCode(),
				shared.step(), shared.message(), steps.stream().map(TestStepResponse::of).toList());
	}

	/**
	 * Without the message: it can name the path of an error condition, which can hold a credential in a filter, and
	 * Spring writes the body of a response to the log.
	 */
	@Override
	public String toString() {
		return "ConnectorTestResponse[status=" + status + ", testedAt=" + testedAt + ", reason=" + reason
				+ ", statusCode=" + statusCode + ", step=" + step + ", steps=" + steps + "]";
	}

}
