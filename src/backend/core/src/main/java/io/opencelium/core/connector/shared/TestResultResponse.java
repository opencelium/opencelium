package io.opencelium.core.connector.shared;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The JSON form of the result of the last test of a connector: the field {@code test} of the read and of each list
 * entry. The response to a test has the same fields and the list of its requests. Each field is in the body, also a
 * field without a value: it is {@code null} then. The time is in ISO 8601 and in UTC.
 *
 * @param status     the status: {@code not-tested}, {@code ok}, {@code auth-failed} or {@code down}
 * @param testedAt   the time of the test, for example {@code 2026-12-16T08:30:00Z}, or {@code null}
 * @param reason     the reason, or {@code null}
 * @param statusCode the status code of the response of the external system, or {@code null}
 * @param step       the ID of the authentication step that failed, or {@code null}
 * @param message    the fixed message of the reason, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorTestResult", description = "The result of the last test of a connector. Each field is in the"
		+ " body, also a field with null. The result holds no value, no header and no body of the external system.")
public record TestResultResponse(@Schema(description = STATUS_DESCRIPTION) String status,
		@Schema(description = TESTED_AT_DESCRIPTION) String testedAt,
		@Schema(description = REASON_DESCRIPTION) String reason,
		@Schema(description = STATUS_CODE_DESCRIPTION) Integer statusCode,
		@Schema(description = STEP_DESCRIPTION) String step,
		@Schema(description = MESSAGE_DESCRIPTION) String message) {

	/** The description of the field {@code status}, which each response with a result of a test shares. */
	public static final String STATUS_DESCRIPTION = "The status of the connector: not-tested (no test result, or the"
			+ " values, the proxy, the time limit, the TLS certificate check or the invoker changed after the last"
			+ " test), ok (a 2XX status code and no error condition), auth-failed (the status code 401 or 403 of the"
			+ " test request or of an authentication step, or an error condition or no value of an authentication"
			+ " step) or down (each other case).";

	/** The description of the field {@code testedAt}, which each response with a result of a test shares. */
	public static final String TESTED_AT_DESCRIPTION = "The time of the test in ISO 8601 and in UTC, for example"
			+ " 2026-12-16T08:30:00Z; null for not-tested.";

	/** The reasons of a failed request, which each description of a field {@code reason} lists. */
	public static final String REASON_LIST = "incorrect-value (a value has a character that a header cannot have, for"
			+ " example a line break, or is above a limit, so core did not send the request), proxy, no-connection,"
			+ " tls, status-code, timeout, too-large, error-condition or no-value (the path of a step reference finds"
			+ " no text, number, true or false in the response of its authentication step)";

	/** The description of the field {@code reason}, which each response with a result of a test shares. */
	public static final String REASON_DESCRIPTION = "The reason of a status other than ok: " + REASON_LIST
			+ "; null for ok and for not-tested.";

	/** The description of the field {@code statusCode}, which each response with a result of a test shares. */
	public static final String STATUS_CODE_DESCRIPTION = "The status code of the response of the external system; null"
			+ " when no response came and for not-tested.";

	/** The description of the field {@code step}, which each response with a result of a test shares. */
	public static final String STEP_DESCRIPTION = "The ID of the authentication step that failed: the test sent no"
			+ " further request. Null when no authentication step failed, also when the test request failed, and for"
			+ " not-tested.";

	/** The description of the field {@code message}, which each response with a result of a test shares. */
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

	/** Without the message: it can name the path of an error condition, which can hold a credential in a filter. */
	@Override
	public String toString() {
		return "TestResultResponse[status=" + status + ", testedAt=" + testedAt + ", reason=" + reason
				+ ", statusCode=" + statusCode + ", step=" + step + "]";
	}

}
