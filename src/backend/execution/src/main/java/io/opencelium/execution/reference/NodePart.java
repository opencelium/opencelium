package io.opencelium.execution.reference;

/** What a reference reads from a node with a request: a part of the request or of the response, or if the request failed. */
public enum NodePart {

	/** {@code rq.path}: the path parameters of the request. */
	REQUEST_PATH("rq.path"),

	/** {@code rq.query}: the query parameters of the request. */
	REQUEST_QUERY("rq.query"),

	/** {@code rq.header}: the headers of the request. */
	REQUEST_HEADER("rq.header"),

	/** {@code rq.body}: the body of the request. */
	REQUEST_BODY("rq.body"),

	/** {@code rs.status}: the status code of the response. */
	RESPONSE_STATUS("rs.status"),

	/** {@code rs.header}: the headers of the response. */
	RESPONSE_HEADER("rs.header"),

	/** {@code rs.body}: the body of the response. */
	RESPONSE_BODY("rs.body"),

	/** {@code failed}: {@code true} after a failed request of the node, and {@code false} after a correct one. */
	FAILED("failed");

	private final String text;

	NodePart(String text) {
		this.text = text;
	}

	/** @return the text of the part in a reference, for example {@code rs.body} */
	String text() {
		return text;
	}

}
