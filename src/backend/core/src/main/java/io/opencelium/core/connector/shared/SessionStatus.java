package io.opencelium.core.connector.shared;

public enum SessionStatus {

	ACTIVE("active"),

	NONE("none");

	private final String text;

	SessionStatus(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

}
