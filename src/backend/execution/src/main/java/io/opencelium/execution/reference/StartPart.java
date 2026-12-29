package io.opencelium.execution.reference;

/** The references in stored workflows have these texts. */
public enum StartPart {

	QUERY("query"),

	HEADER("header"),

	BODY("body");

	private final String text;

	StartPart(String text) {
		this.text = text;
	}

	String text() {
		return text;
	}

}
