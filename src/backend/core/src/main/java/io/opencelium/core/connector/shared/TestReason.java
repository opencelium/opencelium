package io.opencelium.core.connector.shared;

/** The reason of a test result that is not {@code ok}. Each reason has its text in the API and in the stored result. */
public enum TestReason {

	/**
	 * A value has a character that a header cannot have, for example a line break, or is above a limit. Core does not send
	 * the request.
	 */
	INCORRECT_VALUE("incorrect-value"),

	/** Core cannot connect to the proxy, or the proxy refuses the request. */
	PROXY("proxy"),

	/** Core cannot connect to the host, for example an unknown host name. */
	NO_CONNECTION("no-connection"),

	/** The TLS connection fails, for example the check of the TLS certificate refuses the certificate. */
	TLS("tls"),

	/** The status code of the response is outside {@code 2XX}, also a redirect. */
	STATUS_CODE("status-code"),

	/** The full response does not come in the time limit of the connector. */
	TIMEOUT("timeout"),

	/** The response body is larger than the limit of the size of a response body. */
	TOO_LARGE("too-large"),

	/** An error condition of the test operation or of an authentication step applies. */
	ERROR_CONDITION("error-condition"),

	/**
	 * The path of a step reference finds no text, number, {@code true} or {@code false} in the response of its
	 * authentication step.
	 */
	NO_VALUE("no-value");

	private final String text;

	TestReason(String text) {
		this.text = text;
	}

	/** @return the text of the reason in the API and in the stored result, for example {@code status-code} */
	public String text() {
		return text;
	}

	/**
	 * @param text the text of a reason as the stored result gives it
	 * @return the reason with the text
	 * @throws IllegalStateException when no reason has the text; the message holds no part of the text
	 */
	public static TestReason of(String text) {
		for (TestReason reason : values()) {
			if (reason.text.equals(text)) {
				return reason;
			}
		}
		throw new IllegalStateException("A stored test result has no reason that core knows.");
	}

}
