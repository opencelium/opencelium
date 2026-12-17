package io.opencelium.core.connector.shared;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The JSON form of the result of the last test of a connector: the body of the response to a test, and the field
 * {@code test} of the read and of each list entry. Each field is in the body, also a field without a value: it is
 * {@code null} then. The time is in ISO 8601 and in UTC.
 *
 * @param status     the status: {@code not-tested}, {@code ok}, {@code auth-failed} or {@code down}
 * @param testedAt   the time of the test, for example {@code 2026-12-16T08:30:00Z}, or {@code null}
 * @param reason     the reason, or {@code null}
 * @param statusCode the status code of the response of the external system, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorTestResult", description = "The result of the last test of a connector. Each field is in the"
		+ " body, also a field with null. The result holds no value, no header and no body of the external system.")
public record TestResultResponse(
		@Schema(description = "The status of the connector: not-tested (no test result, or the values, the proxy, the"
				+ " time limit, the TLS certificate check or the invoker changed after the last test), ok (a 2XX"
				+ " status code and no error condition), auth-failed (the status code 401 or 403) or down (each"
				+ " other case).")
		String status,
		@Schema(description = "The time of the test in ISO 8601 and in UTC, for example 2026-12-16T08:30:00Z; null for"
				+ " not-tested.") String testedAt,
		@Schema(description = "The reason of a status other than ok: proxy, no-connection, tls, status-code, timeout,"
				+ " too-large or error-condition; null for ok and for not-tested.") String reason,
		@Schema(description = "The status code of the response of the external system; null when no response came and"
				+ " for not-tested.") Integer statusCode) {

	public static TestResultResponse of(TestResult result) {
		return new TestResultResponse(result.status().text(),
				result.testedAt() == null ? null : result.testedAt().toString(),
				result.reason() == null ? null : result.reason().text(), result.statusCode());
	}

}
