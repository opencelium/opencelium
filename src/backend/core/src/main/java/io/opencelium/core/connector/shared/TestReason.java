package io.opencelium.core.connector.shared;

/** The API and the stored connectors hold these texts. */
public enum TestReason {

	INCORRECT_VALUE("incorrect-value"),

	PROXY("proxy"),

	NO_CONNECTION("no-connection"),

	TLS("tls"),

	STATUS_CODE("status-code"),

	TIMEOUT("timeout"),

	TOO_LARGE("too-large"),

	ERROR_CONDITION("error-condition"),

	NO_VALUE("no-value");

	private final String text;

	TestReason(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

	public static TestReason of(String text) {
		for (TestReason reason : values()) {
			if (reason.text.equals(text)) {
				return reason;
			}
		}
		throw new IllegalStateException("A stored test result has no reason that core knows.");
	}

}
