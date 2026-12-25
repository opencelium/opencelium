package io.opencelium.execution.ocel;

import java.util.Locale;

/**
 * The reason why a run has no value for a {@link ValueQuestion}. An error has the reason in lower case with hyphens, for
 * example {@code no-place}. An HTTP client compares this text, so a constant keeps its name.
 */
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
	NO_PLACE;

	/** @return the reason as the errors of a run have it, for example {@code no-place} */
	public String text() {
		return name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

}
