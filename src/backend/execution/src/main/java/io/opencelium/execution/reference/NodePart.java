package io.opencelium.execution.reference;

/** The references in stored workflows have these texts. */
public enum NodePart {

	REQUEST_PATH("rq.path"),

	REQUEST_QUERY("rq.query"),

	REQUEST_HEADER("rq.header"),

	REQUEST_BODY("rq.body"),

	RESPONSE_STATUS("rs.status"),

	RESPONSE_HEADER("rs.header"),

	RESPONSE_BODY("rs.body"),

	FAILED("failed");

	private final String text;

	NodePart(String text) {
		this.text = text;
	}

	String text() {
		return text;
	}

}
