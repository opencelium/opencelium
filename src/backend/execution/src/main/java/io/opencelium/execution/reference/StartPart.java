package io.opencelium.execution.reference;

/** The part of the start data of a workflow that a reference reads. */
public enum StartPart {

	/** {@code webhook.query}: the query parameters. */
	QUERY,

	/** {@code webhook.header}: the headers. */
	HEADER,

	/** {@code webhook.body}: the body. */
	BODY

}
