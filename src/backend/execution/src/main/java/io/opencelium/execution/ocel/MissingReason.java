package io.opencelium.execution.ocel;

/** The reason why a run has no value for a {@link ValueQuestion}. */
public enum MissingReason {

	/** The node or its LOOP did not execute, for example in the other branch of an IF, or the node got no response. */
	NOT_EXECUTED,

	/** The LOOP does not have the round. */
	NO_ROUND,

	/** The request, the response or the start data does not have the part. */
	NO_PART,

	/** The run has no global variable with the name. */
	NO_VARIABLE,

	/** The node has no connector, or the connector has no public item with the name and with a value. */
	NO_ITEM,

	/** A path other than {@code $} reads a body of a response or of the start data that is a text. */
	NOT_READABLE,

	/** The path gives no result, also in a text or a number. */
	NO_PLACE

}
