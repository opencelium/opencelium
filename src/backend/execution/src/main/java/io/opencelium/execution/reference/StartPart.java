package io.opencelium.execution.reference;

/** The part of the start data of a workflow that a reference reads. */
public enum StartPart {

	/** {@code webhook.query}: the query parameters. */
	QUERY("query"),

	/** {@code webhook.header}: the headers. */
	HEADER("header"),

	/** {@code webhook.body}: the body. */
	BODY("body");

	private final String text;

	StartPart(String text) {
		this.text = text;
	}

	/** @return the text of the part in a reference, for example {@code body} */
	String text() {
		return text;
	}

}
