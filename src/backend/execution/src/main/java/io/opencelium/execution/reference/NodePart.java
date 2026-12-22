package io.opencelium.execution.reference;

/** The part of the request or of the response of a node that a reference reads. */
public enum NodePart {

	/** {@code rq.path}: the path parameters of the request. */
	REQUEST_PATH,

	/** {@code rq.query}: the query parameters of the request. */
	REQUEST_QUERY,

	/** {@code rq.header}: the headers of the request. */
	REQUEST_HEADER,

	/** {@code rq.body}: the body of the request. */
	REQUEST_BODY,

	/** {@code rs.status}: the status code of the response. */
	RESPONSE_STATUS,

	/** {@code rs.header}: the headers of the response. */
	RESPONSE_HEADER,

	/** {@code rs.body}: the body of the response. */
	RESPONSE_BODY

}
