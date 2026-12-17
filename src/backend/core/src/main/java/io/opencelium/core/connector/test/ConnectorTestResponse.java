package io.opencelium.core.connector.test;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestResultResponse;

/**
 * The JSON form of the response to a test of a connector: the fields of the result that the read keeps, and the ID of
 * the authentication step that failed. Each field is in the body, also a field without a value: it is {@code null}
 * then. The time is in ISO 8601 and in UTC.
 *
 * @param status     the status: {@code ok}, {@code auth-failed} or {@code down}
 * @param testedAt   the time of the test, for example {@code 2026-12-16T08:30:00Z}
 * @param reason     the reason, or {@code null}
 * @param statusCode the status code of the response of the external system, or {@code null}
 * @param step       the ID of the authentication step that failed, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorTestResponse", description = "The response to a test of a connector: the result of the test"
		+ " and the ID of the authentication step that failed. Each field is in the body, also a field with null. The"
		+ " response holds no value, no header and no body of the external system.")
record ConnectorTestResponse(@Schema(description = TestResultResponse.STATUS_DESCRIPTION) String status,
		@Schema(description = TestResultResponse.TESTED_AT_DESCRIPTION) String testedAt,
		@Schema(description = TestResultResponse.REASON_DESCRIPTION) String reason,
		@Schema(description = TestResultResponse.STATUS_CODE_DESCRIPTION) Integer statusCode,
		@Schema(description = "The ID of the authentication step that failed: the test sent no further request. Null"
				+ " when no authentication step failed, also when the test request failed.") String step) {

	/**
	 * @param result the result of the test
	 * @param step   the ID of the authentication step that failed; {@code null} when no authentication step failed
	 */
	static ConnectorTestResponse of(TestResult result, String step) {
		TestResultResponse shared = TestResultResponse.of(result);
		return new ConnectorTestResponse(shared.status(), shared.testedAt(), shared.reason(), shared.statusCode(),
				step);
	}

}
