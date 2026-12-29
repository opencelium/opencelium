package io.opencelium.core.connector.shared;

import java.time.Instant;

public record TestResult(TestStatus status, Instant testedAt, TestReason reason, Integer statusCode, String step,
		String message) {

	public static final TestResult NOT_TESTED = new TestResult(TestStatus.NOT_TESTED, null, null, null, null, null);

	/** Without the message: it can name a path, and the filter of a path can hold a credential. */
	@Override
	public String toString() {
		return "TestResult[status=" + status + ", testedAt=" + testedAt + ", reason=" + reason
				+ ", statusCode=" + statusCode + ", step=" + step + "]";
	}

}
