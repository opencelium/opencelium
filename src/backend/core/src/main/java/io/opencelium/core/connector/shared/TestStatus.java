package io.opencelium.core.connector.shared;

/** The status of a connector after its last test. Each status has its text in the API and in the stored result. */
public enum TestStatus {

	/** The connector has no test result. */
	NOT_TESTED("not-tested"),

	/** The external system answered with a {@code 2XX} status code and no error condition applied. */
	OK("ok"),

	/**
	 * The external system refused the credentials: the status code of the test request or of an authentication step was
	 * 401 or 403, or an error condition or a missing value of an authentication step shows that the step failed.
	 */
	AUTH_FAILED("auth-failed"),

	/** The external system does not answer as the invoker expects. */
	DOWN("down");

	private final String text;

	TestStatus(String text) {
		this.text = text;
	}

	/** @return the text of the status in the API and in the stored result, for example {@code auth-failed} */
	public String text() {
		return text;
	}

	/**
	 * @param text the text of a status as the stored result gives it
	 * @return the status with the text
	 * @throws IllegalStateException when no status has the text; the message holds no part of the text
	 */
	public static TestStatus of(String text) {
		for (TestStatus status : values()) {
			if (status.text.equals(text)) {
				return status;
			}
		}
		throw new IllegalStateException("A stored test result has no status that core knows.");
	}

}
