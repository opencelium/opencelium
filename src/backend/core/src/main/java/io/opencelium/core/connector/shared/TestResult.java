package io.opencelium.core.connector.shared;

import java.time.Instant;

/**
 * The result of the last test of a connector, in the form of the read of the connector. It holds no value, no header
 * and no body of the external system.
 *
 * @param status     the status of the connector after the test
 * @param testedAt   the time of the test; {@code null} for a connector without a test result
 * @param reason     the reason of a result that is not {@code ok}; {@code null} for {@code ok} and for a connector
 *                   without a test result
 * @param statusCode the status code of the response of the external system; {@code null} when no response came and for
 *                   a connector without a test result
 * @param step       the ID of the authentication step that failed; {@code null} when no authentication step failed,
 *                   also when the test request failed, and for a connector without a test result
 * @param message    the fixed message of the reason; {@code null} for {@code ok} and for a connector without a test
 *                   result
 */
public record TestResult(TestStatus status, Instant testedAt, TestReason reason, Integer statusCode, String step,
		String message) {

	/** The result of a connector without a test result. */
	public static final TestResult NOT_TESTED = new TestResult(TestStatus.NOT_TESTED, null, null, null, null, null);

	/** Without the message: it can name the path of an error condition, which can hold a credential in a filter. */
	@Override
	public String toString() {
		return "TestResult[status=" + status + ", testedAt=" + testedAt + ", reason=" + reason
				+ ", statusCode=" + statusCode + ", step=" + step + "]";
	}

}
