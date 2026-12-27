package io.opencelium.execution.reference;

/** The reason why a node cannot read the data of a reference. */
public enum ReaderError {

	/** The workflow has no node with the alias. */
	UNKNOWN_NODE,

	/**
	 * The reference reads the request, the response or {@code failed} of an IF, a LOOP, a Parallel or a script, which sends
	 * no request.
	 */
	NO_REQUEST,

	/** The reference reads the result of a node that is no script node. Only a script node has a result. */
	NO_RESULT,

	/** The node is the reader, is later in the order, or is in another branch of the same IF or Parallel. */
	NOT_BEFORE,

	/** The reference reads the element or the number of a round, and the reader is not in the LOOP with the alias. */
	OUTSIDE_LOOP,

	/**
	 * The reference has not exactly 1 round selector for each LOOP around the node that is not around the reader. The
	 * number has no meaning for a node that the reader cannot read, so this reason occurs only when the reader is after
	 * the node.
	 */
	ROUND_SELECTOR_COUNT

}
