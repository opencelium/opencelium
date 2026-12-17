package io.opencelium.core.connector.shared;

/** The status of the connector session of a connector. Each status has its text in the API. */
public enum SessionStatus {

	/** The connector keeps at least 1 value of a step item whose lifetime has not ended. */
	ACTIVE("active"),

	/** The connector keeps no valid value of a step item. */
	NONE("none");

	private final String text;

	SessionStatus(String text) {
		this.text = text;
	}

	/** @return the text of the status in the API, for example {@code active} */
	public String text() {
		return text;
	}

}
