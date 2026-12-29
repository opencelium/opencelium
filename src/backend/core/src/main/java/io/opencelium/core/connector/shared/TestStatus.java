package io.opencelium.core.connector.shared;

/** The API and the stored connectors hold these texts. */
public enum TestStatus {

	NOT_TESTED("not-tested"),

	OK("ok"),

	AUTH_FAILED("auth-failed"),

	DOWN("down");

	private final String text;

	TestStatus(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

	public static TestStatus of(String text) {
		for (TestStatus status : values()) {
			if (status.text.equals(text)) {
				return status;
			}
		}
		throw new IllegalStateException("A stored test result has no status that core knows.");
	}

}
