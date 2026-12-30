package io.opencelium.core.connector.shared;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorTestResult", description = "The result of the last test of a connector. Each field is in the"
		+ " body, also a field with null. The result holds no value, no header and no body of the external system.")
public record TestResultResponse(@Schema(description = STATUS_DESCRIPTION) String status,
		@Schema(description = TESTED_AT_DESCRIPTION) String testedAt,
		@Schema(description = REASON_DESCRIPTION) String reason,
		@Schema(description = STATUS_CODE_DESCRIPTION) Integer statusCode,
		@Schema(description = STEP_DESCRIPTION) String step,
		@Schema(description = MESSAGE_DESCRIPTION) String message) {

	public static final String STATUS_DESCRIPTION = "The status of the connector: not-tested (no test result, or the"
			+ " values, the proxy, the time limit, the TLS certificate check or the invoker changed after the last"
			+ " test, or a global variable that the connector uses got a new value after it), ok (a 2XX status code and"
			+ " no error condition), auth-failed (the status code 401 or 403 of the test request or of an"
			+ " authentication step, or an error condition or no value of an authentication step) or down (each other"
			+ " case).";

	public static final String TESTED_AT_DESCRIPTION = "The time of the test in ISO 8601 and in UTC, for example"
			+ " 2026-12-16T08:30:00Z; null for not-tested.";

	public static final String REASON_LIST = "incorrect-value (a value has a character that a header cannot have, for"
			+ " example a line break, or is above a limit, so core did not send the request), proxy, no-connection,"
			+ " tls, status-code, timeout, too-large, error-condition or no-value (the path of a step reference finds"
			+ " no text, number, true or false in the response of its authentication step)";

	public static final String REASON_DESCRIPTION = "The reason of a status other than ok: " + REASON_LIST
			+ "; null for ok and for not-tested.";

	public static final String STATUS_CODE_DESCRIPTION = "The status code of the response of the external system; null"
			+ " when no response came and for not-tested.";

	public static final String STEP_DESCRIPTION = "The ID of the authentication step that failed: the test sent no"
			+ " further request. Null when no authentication step failed, also when the test request failed, and for"
			+ " not-tested.";

	public static final String MESSAGE_DESCRIPTION = "The fixed message of the reason, in English. It names the request"
			+ " that failed and tells what to examine, for example the items that the request uses; it can also name the"
			+ " status code, the host, the time limit of the connector, or the path of a step reference or of an error"
			+ " condition. It names at most 5 items and 5 paths, and then the number of the others, for example \"and 2"
			+ " more\". It has at most 2000 characters: a longer message is cut at the end and ends with \"...\". It holds"
			+ " no value of an item, no header and no body. Null for ok and for not-tested.";

	public static TestResultResponse of(TestResult result) {
		return new TestResultResponse(result.status().text(),
				result.testedAt() == null ? null : result.testedAt().toString(),
				result.reason() == null ? null : result.reason().text(), result.statusCode(), result.step(),
				result.message());
	}

	/** Without the message: it can name a path, and the filter of a path can hold a credential. */
	@Override
	public String toString() {
		return "TestResultResponse[status=" + status + ", testedAt=" + testedAt + ", reason=" + reason
				+ ", statusCode=" + statusCode + ", step=" + step + "]";
	}

}
